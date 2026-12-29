package com.nexa.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executors
import android.os.Handler
import android.os.Looper

private val FaceViolet = Color(0xFF9B6CFF)
private val FacePanel = Color(0xFF141D2D)

/**
 * Face verification capture UI.
 * Identity is intentionally not approved by this screen: a licensed, bundled
 * MobileFaceNet model and calibrated threshold are required for a real match.
 */
@Composable
internal fun NexaFaceVerificationDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var referenceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cameraGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var cameraRequested by remember { mutableStateOf(false) }
    var faceState by remember { mutableStateOf(NexaFaceLivenessAnalyzer.State()) }
    var stage by remember { mutableStateOf("reference") }
    var resultMessage by remember { mutableStateOf("Choose a clear photo showing only your face.") }
    var savedVerificationStatus by remember { mutableStateOf(context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).getString("face_verification_status", "not_started") ?: "not_started") }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var referenceCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var matchResultText by remember { mutableStateOf("Identity match: waiting") }

    val referencePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bitmap = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input)?.let { source ->
                    val ratio = minOf(1f, 900f / maxOf(source.width, source.height).toFloat())
                    if (ratio < 1f) Bitmap.createScaledBitmap(source, (source.width * ratio).toInt(), (source.height * ratio).toInt(), true) else source
                }
            }
        }.getOrNull()
        if (bitmap == null) {
            resultMessage = "Could not read that image. Choose another photo."
        } else {
            resultMessage = "Checking the reference photo…"
            val options = FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .build()
            val validator = FaceDetection.getClient(options)
            validator.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { faces ->
                    validator.close()
                    if (faces.size != 1) {
                        bitmap.recycle()
                        resultMessage = if (faces.isEmpty()) "No face found in that photo. Choose a clear front-facing photo."
                        else "More than one face found. Choose a photo with only you."
                    } else {
                        referenceBitmap = bitmap
                        stage = "camera"
                        savedVerificationStatus = "pending_live_check"
                        context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit()
                            .putString("face_verification_status", savedVerificationStatus)
                            .putLong("face_verification_updated_at", System.currentTimeMillis()).apply()
                        resultMessage = "One face detected in the reference photo. Complete the live camera challenge."
                    }
                }
                .addOnFailureListener {
                    validator.close()
                    bitmap.recycle()
                    resultMessage = "Could not verify the reference photo. Please choose another."
                }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraGranted = granted
        if (!granted) resultMessage = "Camera permission is required for the live check."
    }

    LaunchedEffect(stage, cameraGranted) {
        if ((stage == "camera" || stage == "reference_camera") && !cameraGranted) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraProvider?.unbindAll()
            cameraExecutor.shutdown()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0B1220),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(FaceViolet.copy(alpha = .18f)), Alignment.Center) {
                    Icon(Icons.Default.Face, null, tint = FaceViolet)
                }
                Spacer(Modifier.width(11.dp))
                Column {
                    Text("Face verification", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Private • On-device processing", color = Color(0xFF9AAAC0), fontSize = 11.sp)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FaceStep("01", "Reference", stage == "reference" || referenceBitmap != null)
                    FaceStep("02", "Live check", stage == "camera" || stage == "result")
                    FaceStep("03", "Match", false)
                }
                Spacer(Modifier.height(14.dp))
                if (referenceBitmap == null) {
                    Box(
                        Modifier.fillMaxWidth().height(154.dp).clip(RoundedCornerShape(18.dp))
                            .background(FacePanel).border(1.dp, FaceViolet.copy(alpha = .35f), RoundedCornerShape(18.dp)),
                        Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.AddAPhoto, null, tint = FaceViolet, modifier = Modifier.size(34.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("Add your reference photo", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("Front-facing • Good lighting • No filters", color = Color(0xFF9AAAC0), fontSize = 10.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { stage = "reference_camera" }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = FaceViolet), shape = RoundedCornerShape(13.dp)) {
                        Icon(Icons.Default.PhotoCamera, null)
                        Spacer(Modifier.width(7.dp))
                        Text("Take reference selfie")
                    }
                    Spacer(Modifier.height(7.dp))
                    OutlinedButton(onClick = { referencePicker.launch("image/*") }, modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(13.dp)) {
                        Icon(Icons.Default.PhotoLibrary, null)
                        Spacer(Modifier.width(7.dp))
                        Text("Choose from gallery")
                    }
                    if (stage == "reference_camera") {
                        Spacer(Modifier.height(10.dp))
                        if (cameraGranted) {
                            AndroidView(
                                modifier = Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(16.dp)),
                                factory = { ctx ->
                                    val previewView = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                                    providerFuture.addListener({
                                        runCatching {
                                            val provider = providerFuture.get()
                                            cameraProvider = provider
                                            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                                            val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                                            referenceCapture = capture
                                            provider.unbindAll()
                                            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, capture)
                                        }.onFailure { error ->
                                            resultMessage = "Front camera could not start: " + (error.message ?: "camera unavailable")
                                        }
                                    }, ContextCompat.getMainExecutor(ctx))
                                    previewView
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    val capture = referenceCapture
                                    if (capture == null) {
                                        resultMessage = "Camera is still starting. Please wait a moment."
                                    } else {
                                        val photoFile = java.io.File(context.cacheDir, "nexa-reference-" + System.currentTimeMillis() + ".jpg")
                                        val output = ImageCapture.OutputFileOptions.Builder(photoFile).build()
                                        capture.takePicture(output, ContextCompat.getMainExecutor(context),
                                            object : ImageCapture.OnImageSavedCallback {
                                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                                    val bitmap = BitmapFactory.decodeFile(photoFile.absolutePath)
                                                    photoFile.delete()
                                                    if (bitmap == null) {
                                                        resultMessage = "Could not read the captured photo. Try again."
                                                        return
                                                    }
                                                    resultMessage = "Checking your camera selfie…"
                                                    val options = FaceDetectorOptions.Builder()
                                                        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                                                        .build()
                                                    val validator = FaceDetection.getClient(options)
                                                    validator.process(InputImage.fromBitmap(bitmap, 0))
                                                        .addOnSuccessListener { faces ->
                                                            validator.close()
                                                            if (faces.size != 1) {
                                                                bitmap.recycle()
                                                                resultMessage = if (faces.isEmpty()) "No face found. Take a clear, front-facing selfie."
                                                                else "More than one face found. Take a selfie with only you."
                                                            } else {
                                                                val ratio = minOf(1f, 900f / maxOf(bitmap.width, bitmap.height).toFloat())
                                                                referenceBitmap = if (ratio < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true).also { bitmap.recycle() } else bitmap
                                                                stage = "camera"
                                                                savedVerificationStatus = "pending_live_check"
                                                                context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit()
                                                                    .putString("face_verification_status", savedVerificationStatus)
                                                                    .putLong("face_verification_updated_at", System.currentTimeMillis()).apply()
                                                                resultMessage = "Reference selfie ready. Complete the live camera challenge."
                                                            }
                                                        }
                                                        .addOnFailureListener {
                                                            validator.close()
                                                            bitmap.recycle()
                                                            resultMessage = "Could not check the camera selfie. Please try again."
                                                        }
                                                }
                                                override fun onError(exception: ImageCaptureException) {
                                                    photoFile.delete()
                                                    resultMessage = "Camera capture failed. Please try again."
                                                }
                                            })
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = FaceViolet),
                                shape = RoundedCornerShape(13.dp)
                            ) {
                                Icon(Icons.Default.PhotoCamera, null)
                                Spacer(Modifier.width(7.dp))
                                Text("Capture reference selfie")
                            }
                        } else {
                            Text("Allow camera permission to take a reference selfie.", color = Color(0xFF9AAAC0), fontSize = 11.sp)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.foundation.Image(
                            referenceBitmap!!.asImageBitmap(), null,
                            Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp)),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                                Text("Reference photo ready", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text("Preview stays visible during the live check", color = Color(0xFF9AAAC0), fontSize = 10.sp)
                            }
                            TextButton(onClick = { referenceBitmap = null; stage = "reference"; faceState = NexaFaceLivenessAnalyzer.State(); savedVerificationStatus = "not_started"; context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit().remove("face_liveness_status").remove("face_liveness_checked_at").putString("face_verification_status", "not_started").putLong("face_verification_updated_at", System.currentTimeMillis()).apply() }) {
                                Text("Change", color = FaceViolet)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (cameraGranted) {
                        val analyzer = remember {
                            NexaFaceLivenessAnalyzer { next ->
                                Handler(Looper.getMainLooper()).post {
                                    faceState = next
                                    if (next.challengePassed && stage != "result") {
                                        stage = "result"
                                        savedVerificationStatus = "pending_identity_match"
                                        resultMessage = "Liveness passed. Capturing a fresh live frame for local identity matching…"
                                        context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE)
                                            .edit()
                                            .putString("face_liveness_status", "passed")
                                            .putLong("face_liveness_checked_at", System.currentTimeMillis())
                                            .putString("face_verification_status", savedVerificationStatus)
                                            .putLong("face_verification_updated_at", System.currentTimeMillis())
                                            .apply()
                                        val capture = imageCapture
                                        val reference = referenceBitmap
                                        if (capture == null || reference == null) {
                                            savedVerificationStatus = "failed"
                                            matchResultText = "Identity match failed: camera capture unavailable"
                                            resultMessage = matchResultText
                                            context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit()
                                                .putString("face_verification_status", "failed")
                                                .putLong("face_verification_updated_at", System.currentTimeMillis()).apply()
                                        } else {
                                            val photoFile = java.io.File(context.cacheDir, "nexa-live-face-${System.currentTimeMillis()}.jpg")
                                            capture.takePicture(
                                                ImageCapture.OutputFileOptions.Builder(photoFile).build(),
                                                cameraExecutor,
                                                object : ImageCapture.OnImageSavedCallback {
                                                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                                        val live = BitmapFactory.decodeFile(photoFile.absolutePath)?.let { decoded ->
                                                            val rotation = runCatching { ExifInterface(photoFile.absolutePath).rotationDegrees }.getOrDefault(0)
                                                            if (rotation == 0) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(rotation.toFloat()) }, true).also { if (it !== decoded) decoded.recycle() }
                                                        }
                                                        photoFile.delete()
                                                        if (live == null) {
                                                            Handler(Looper.getMainLooper()).post {
                                                                savedVerificationStatus = "failed"
                                                                matchResultText = "Identity match failed: live frame could not be read"
                                                                resultMessage = matchResultText
                                                            }
                                                            return
                                                        }
                                                        runCatching {
                                                            NexaMobileFaceMatcher(context).use { matcher -> matcher.compare(reference, live) }
                                                        }.onSuccess { match ->
                                                            Handler(Looper.getMainLooper()).post {
                                                                savedVerificationStatus = if (match.matched) "match_passed_local" else "failed"
                                                                matchResultText = if (match.matched) "Local similarity check: PASSED (not verified)" else "Local similarity check: FAILED"
                                                                resultMessage = "${matchResultText} • cosine ${"%.3f".format(match.cosineSimilarity)} • angle ${"%.1f".format(match.angleDegrees)}°"
                                                                context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit()
                                                                    .putString("face_verification_status", savedVerificationStatus)
                                                                    .putLong("face_verification_updated_at", System.currentTimeMillis())
                                                                    .putFloat("face_match_cosine", match.cosineSimilarity)
                                                                    .apply()
                                                            }
                                                        }.onFailure { error ->
                                                            Handler(Looper.getMainLooper()).post {
                                                                savedVerificationStatus = "failed"
                                                                matchResultText = "Identity match unavailable: ${error.message ?: "model error"}"
                                                                resultMessage = matchResultText
                                                                context.getSharedPreferences("nexa_local_profile", Context.MODE_PRIVATE).edit()
                                                                    .putString("face_verification_status", "failed")
                                                                    .putLong("face_verification_updated_at", System.currentTimeMillis()).apply()
                                                            }
                                                        }
                                                        live.recycle()
                                                    }
                                                    override fun onError(exception: ImageCaptureException) {
                                                        photoFile.delete()
                                                        Handler(Looper.getMainLooper()).post {
                                                            savedVerificationStatus = "failed"
                                                            matchResultText = "Identity match failed: camera capture error"
                                                            resultMessage = matchResultText
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        DisposableEffect(analyzer) {
                            onDispose { analyzer.close() }
                        }
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(18.dp)),
                            factory = { ctx ->
                                val previewView = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                                providerFuture.addListener({
                                    runCatching {
                                        val provider = providerFuture.get()
                                        cameraProvider = provider
                                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                                        val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                                        imageCapture = capture
                                        val analysis = ImageAnalysis.Builder()
                                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                            .build().also { it.setAnalyzer(cameraExecutor, analyzer) }
                                        provider.unbindAll()
                                        provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis, capture)
                                    }.onFailure { error -> resultMessage = "Camera could not start: ${error.message ?: "check camera permission and front camera"}" }
                                }, ContextCompat.getMainExecutor(ctx))
                                previewView
                            }
                        )
                        Spacer(Modifier.height(9.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(if (faceState.faceDetected) Color(0xFF45D6A2) else Color(0xFFFFB454)))
                            Spacer(Modifier.width(7.dp))
                            Text(if (faceState.faceDetected) "Face detected" else "Looking for one face…", color = Color.White, fontSize = 11.sp)
                        }
                        Text(faceState.message, color = FaceViolet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        if (stage == "result") {
                            Spacer(Modifier.height(8.dp))
                            Text(matchResultText, color = if (savedVerificationStatus == "match_passed_local") Color(0xFF45D6A2) else Color(0xFFFFB454), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text("Saved status: " + savedVerificationStatus, color = Color(0xFF9AAAC0), fontSize = 10.sp)
                        }
                    } else {
                        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(18.dp)).background(FacePanel), Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.NoPhotography, null, tint = FaceViolet, modifier = Modifier.size(30.dp))
                                Text("Camera permission needed", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(resultMessage, color = Color(0xFF9AAAC0), fontSize = 10.sp, lineHeight = 15.sp, textAlign = TextAlign.Center)
                Text("This is an experimental on-device similarity check, not a certified identity verification or anti-spoof guarantee.", color = Color(0xFF77869B),
                    fontSize = 9.sp, lineHeight = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = FaceViolet) }
        }
    )
}

@Composable
private fun RowScope.FaceStep(number: String, label: String, active: Boolean) {
    Row(
        Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
            .background(if (active) FaceViolet.copy(alpha = .18f) else FacePanel)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(number, color = if (active) FaceViolet else Color(0xFF718096), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(5.dp))
        Text(label, color = if (active) Color.White else Color(0xFF718096), fontSize = 9.sp, fontWeight = FontWeight.Medium)
    }
}
