package id.rikh.stow

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat

@Composable
fun CaptureScreen(app: AppState) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var torch by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.importUri(uri, "")
    }
    LaunchedEffect(Unit) { if (!granted) askCamera.launch(Manifest.permission.CAMERA) }

    val controller = remember(granted) {
        if (!granted) null else LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        }
    }
    DisposableEffect(controller) {
        val owner = context as? ComponentActivity
        if (controller != null && owner != null) runCatching { controller.bindToLifecycle(owner) }.onFailure { error = "The camera could not start." }
        onDispose { runCatching { controller?.unbind() } }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Add a document", { app.back() })
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            if (controller != null) {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            this.controller = controller
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Tx("Camera access is off.", 16.sp, align = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    SxOutlineButton("Allow camera") { askCamera.launch(Manifest.permission.CAMERA) }
                    Spacer(Modifier.height(12.dp))
                    Tx("You can also choose a file with the folder button below.", 13.sp, Sx.Dim, align = TextAlign.Center)
                }
            }
            Canvas(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 56.dp)) {
                val l = 28.dp.toPx()
                val sw = 3.dp.toPx()
                val w = size.width
                val h = size.height
                fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                    drawLine(Sx.Mint, Offset(x, y), Offset(x + dx * l, y), sw, StrokeCap.Round)
                    drawLine(Sx.Mint, Offset(x, y), Offset(x, y + dy * l), sw, StrokeCap.Round)
                }
                corner(0f, 0f, 1f, 1f); corner(w, 0f, -1f, 1f); corner(0f, h, 1f, -1f); corner(w, h, -1f, -1f)
            }
            Column(
                Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC0D1420)).border(1.dp, Sx.Stroke, RoundedCornerShape(16.dp)).padding(12.dp)
            ) {
                Tx("Fill the frame with the document", 14.sp, Sx.Paper, FontWeight.SemiBold)
                Tx(error ?: "Hold the phone flat above it and avoid glare. The text is read on this phone.", 13.sp, if (error != null) Sx.Warn else Sx.Dim, lineHeight = 18.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.clip(RoundedCornerShape(12.dp)).clickable { pick.launch(PICK_TYPES) }.padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FolderGlyph(30.dp)
                Tx("Choose a file", 10.sp, Sx.Dim)
            }
            Box(
                Modifier.size(76.dp).clip(CircleShape).border(4.dp, Sx.Mint, CircleShape).padding(8.dp).clip(CircleShape)
                    .background(if (busy || controller == null) Sx.Paper.copy(alpha = 0.4f) else Sx.Paper)
                    .clickable(enabled = !busy && controller != null, onClickLabel = "Take the photo") {
                        val c = controller ?: return@clickable
                        busy = true
                        error = null
                        val file = app.newPhotoFile()
                        c.takePicture(
                            ImageCapture.OutputFileOptions.Builder(file).build(),
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                    busy = false
                                    app.ingestImage(file.absolutePath)
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    busy = false
                                    error = "The photo failed: ${exception.message ?: "unknown error"}"
                                }
                            },
                        )
                    }
            )
            Column(
                Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = controller != null) {
                    torch = !torch
                    runCatching { controller?.enableTorch(torch) }
                }.padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BoltGlyph(30.dp, if (torch) Sx.Mint else Sx.Paper, filled = torch)
                Tx("Light", 10.sp, Sx.Dim)
            }
        }
    }
}
