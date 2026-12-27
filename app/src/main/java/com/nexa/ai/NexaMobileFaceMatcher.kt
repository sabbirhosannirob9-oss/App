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
            return Result(angle < 35f, cosine, angle)
        } finally {
            detector.close()
        }
    }

    private fun align(bitmap: Bitmap, face: Face): Bitmap {
        val points = listOf(
            face.getLandmark(FaceLandmark.LEFT_EYE)?.position,
            face.getLandmark(FaceLandmark.RIGHT_EYE)?.position,
            face.getLandmark(FaceLandmark.NOSE_BASE)?.position,
            face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position,
            face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
        )
        require(points.all { it != null }) { "Face landmarks not clear enough; retake photo" }
        val box = face.boundingBox
        val side = maxOf(box.width(), box.height()).toFloat() * 1.35f
        val cx = box.centerX().toFloat()
        val cy = box.centerY().toFloat()
        val left = (cx - side / 2f).coerceAtLeast(0f)
        val top = (cy - side / 2f).coerceAtLeast(0f)
        val right = (cx + side / 2f).coerceAtMost(bitmap.width.toFloat())
        val bottom = (cy + side / 2f).coerceAtMost(bitmap.height.toFloat())
        val crop = Bitmap.createBitmap(bitmap, left.toInt(), top.toInt(),
            (right-left).toInt().coerceAtLeast(1), (bottom-top).toInt().coerceAtLeast(1))
        val src = FloatArray(6)
        val eyeL = points[0]!!; val eyeR = points[1]!!; val nose = points[2]!!
        src[0] = eyeL.x - left; src[1] = eyeL.y - top
        src[2] = eyeR.x - left; src[3] = eyeR.y - top
        src[4] = nose.x - left; src[5] = nose.y - top
        val dst = floatArrayOf(32f, 43f, 80f, 43f, 56f, 70f)
        val transform = Matrix()
        check(transform.setPolyToPoly(src, 0, dst, 0, 3)) { "Could not align face landmarks" }
        val aligned = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        Canvas(aligned).drawBitmap(crop, transform, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        if (crop !== bitmap) crop.recycle()
        return aligned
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
