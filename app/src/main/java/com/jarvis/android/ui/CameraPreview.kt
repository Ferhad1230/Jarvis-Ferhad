package com.jarvis.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** Ön kamera önizləməsi + ~700ms-də bir JPEG (≤640px, q72) kadr callback-i. */
@Composable
fun CameraPreview(modifier: Modifier = Modifier, onFrame: (ByteArray) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        var last = 0L
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(executor) { img ->
                    try {
                        val now = System.currentTimeMillis()
                        if (now - last >= 700) {
                            last = now
                            var bmp = img.toBitmap()
                            val m = Matrix()
                            m.postRotate(img.imageInfo.rotationDegrees.toFloat())
                            val longest = maxOf(bmp.width, bmp.height)
                            if (longest > 640) { val s = 640f / longest; m.postScale(s, s) }
                            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                            val out = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 72, out)
                            onFrame(out.toByteArray())
                        }
                    } catch (_: Exception) {
                    } finally {
                        img.close()
                    }
                }
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
            } catch (_: Exception) {}
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            try { provider?.unbindAll() } catch (_: Exception) {}
        }
    }
    AndroidView({ previewView }, modifier)
}

/** Google Code Scanner (kamera icazəsi tələb etmir). */
fun scanQr(ctx: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
    GmsBarcodeScanning.getClient(ctx).startScan()
        .addOnSuccessListener { code -> code.rawValue?.let(onResult) ?: onError("QR boşdur.") }
        .addOnCanceledListener { }
        .addOnFailureListener { onError(it.message ?: "QR oxunmadı.") }
}
