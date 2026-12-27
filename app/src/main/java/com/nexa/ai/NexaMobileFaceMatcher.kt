package com.nexa.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Local MobileFaceNet inference. Both inputs are detected, landmark-aligned,
 * resized to 112x112 RGB and compared with normalized 128-D embeddings.
 * No image or embedding leaves this process.
 */
internal class NexaMobileFaceMatcher(context: Context) : AutoCloseable {
    data class Result(val matched: Boolean, val cosineSimilarity: Float, val angleDegrees: Float)
    private val interpreter: Interpreter

    init {
        val bytes = context.assets.open("face_recognizer.tflite").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
            put(bytes); rewind()
        }
        interpreter = Interpreter(model, Interpreter.Options().apply { setNumThreads(2) })
        require(interpreter.inputTensorCount == 2) { "Unexpected MobileFaceNet input signature" }
    }

    fun compare(reference: Bitmap, live: Bitmap): Result {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .build()
        val detector = FaceDetection.getClient(options)
        try {
            val first = Tasks.awaitFace(detector, reference)
            val second = Tasks.awaitFace(detector, live)
            require(first.size == 1 && second.size == 1) { "Exactly one face must be visible in each image" }
            val a = align(reference, first[0])
            val b = align(live, second[0])
            val inputA = tensor(a)
            val inputB = tensor(b)
            val output = Array(2) { FloatArray(128) }
            interpreter.runForMultipleInputsOutputs(arrayOf(inputA, inputB), mapOf(0 to output))
            val ea = output[0]
            val eb = output[1]
            var dot = 0f; var na = 0f; var nb = 0f
            for (i in 0 until 128) { dot += ea[i] * eb[i]; na += ea[i] * ea[i]; nb += eb[i] * eb[i] }
            val cosine = (dot / (sqrt(na) * sqrt(nb))).coerceIn(-1f, 1f)
            val angle = Math.toDegrees(kotlin.math.acos(cosine).toDouble()).toFloat()
            // Conservative threshold pending device/dataset calibration. Do not treat as
            // a certified identity check; the Qualcomm demo threshold is pipeline-specific.
            return Result(angle < 74.18f, cosine, angle)
        } finally {
            detector.close()
        }
    }

    private fun align(bitmap: Bitmap, face: Face): Bitmap {
        val source = listOf(
            face.getLandmark(FaceLandmark.LEFT_EYE)?.position,
            face.getLandmark(FaceLandmark.RIGHT_EYE)?.position,
            face.getLandmark(FaceLandmark.NOSE_BASE)?.position,
            face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position,
            face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
        )
        require(source.all { it != null }) { "Five facial landmarks are required; retake in better lighting" }
        val src = source.map { it!! }
        val dst = listOf(
            floatArrayOf(30.29f, 51.70f), floatArrayOf(65.53f, 51.50f),
            floatArrayOf(48.03f, 71.74f), floatArrayOf(33.55f, 92.37f),
            floatArrayOf(62.73f, 92.20f)
        )
        val sx = src.map { it.x }.average().toFloat()
        val sy = src.map { it.y }.average().toFloat()
        val tx = dst.map { it[0] }.average().toFloat()
        val ty = dst.map { it[1] }.average().toFloat()
        var dot = 0.0; var cross = 0.0; var denom = 0.0
        for (i in src.indices) {
            val x = src[i].x - sx; val y = src[i].y - sy
            val u = dst[i][0] - tx; val v = dst[i][1] - ty
            dot += x * u + y * v
            cross += x * v - y * u
            denom += x * x + y * y
        }
        require(denom > 1.0) { "Face landmarks are too close together" }
        val a = (dot / denom).toFloat()
        val b = (cross / denom).toFloat()
        val transform = Matrix().apply {
            setValues(floatArrayOf(a, -b, tx - a * sx + b * sy,
                b, a, ty - b * sx - a * sy, 0f, 0f, 1f))
        }
        return Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(bitmap, transform, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
    }

    private fun tensor(bitmap: Bitmap): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(1 * 3 * 112 * 112 * 4).order(ByteOrder.nativeOrder())
        for (channel in 0..2) for (y in 0 until 112) for (x in 0 until 112) {
            val pixel = bitmap.getPixel(x, y)
            val value = when(channel) { 0 -> Color.red(pixel); 1 -> Color.green(pixel); else -> Color.blue(pixel) }
            buffer.putFloat(value / 255f)
        }
        buffer.rewind()
        bitmap.recycle()
        return buffer
    }

    override fun close() = interpreter.close()
}

private object Tasks {
    fun awaitFace(detector: com.google.mlkit.vision.face.FaceDetector, bitmap: Bitmap): List<Face> {
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: List<Face> = emptyList()
        var failure: Exception? = null
        detector.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result = it }
            .addOnFailureListener { failure = it }
            .addOnCompleteListener { latch.countDown() }
        check(latch.await(8, java.util.concurrent.TimeUnit.SECONDS)) { "Face detection timed out" }
        failure?.let { throw it }
        return result
    }
}
