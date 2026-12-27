package com.nexa.ai

import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * On-device face gate and basic active-liveness challenge.
 *
 * This class deliberately does NOT claim identity matching: ML Kit detects faces
 * and facial signals, but does not produce identity embeddings. A separately
 * licensed embedding model must be integrated before a profile can be marked verified.
 */
internal class NexaFaceLivenessAnalyzer(
    private val onState: (State) -> Unit
) : ImageAnalysis.Analyzer, AutoCloseable {

    enum class Challenge { BLINK, TURN_LEFT, TURN_RIGHT }

    data class State(
        val faceDetected: Boolean = false,
        val faceCount: Int = 0,
        val challenge: Challenge = Challenge.BLINK,
        val challengePassed: Boolean = false,
        val message: String = "Position your face inside the frame"
    )

    private val detector: FaceDetector
    private val completed = AtomicBoolean(false)
    @Volatile private var closed = false
    @Volatile private var eyesWereClosed = false
    @Volatile private var neutralHeadSeen = false
    @Volatile private var state = State(challenge = Challenge.values()[Random.nextInt(3)])

    init {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .enableTracking()
            .build()
        detector = FaceDetection.getClient(options)
        onState(state.copy(message = challengeMessage(state.challenge)))
    }

    @ExperimentalGetImage
    override fun analyze(imageProxy: ImageProxy) {
        if (closed || completed.get()) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }
        val input = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        detector.process(input)
            .addOnSuccessListener { faces -> handleFaces(faces) }
            .addOnFailureListener {
                publish(state.copy(faceDetected = false, message = "Could not analyse this frame. Try again."))
            }
            .addOnCompleteListener { imageProxy.close() }
    }

    @Synchronized
    private fun handleFaces(faces: List<Face>) {
        if (closed || completed.get()) return
        if (faces.size != 1) {
            eyesWereClosed = false
            neutralHeadSeen = false
            publish(state.copy(faceDetected = false, faceCount = faces.size, message =
                if (faces.isEmpty()) "No face detected. Move into the frame."
                else "Only one face should be visible."))
            return
        }

        val face = faces.first()
        val next = state.copy(faceDetected = true, faceCount = 1)
        val passed = when (state.challenge) {
            Challenge.BLINK -> {
                val left = face.leftEyeOpenProbability
                val right = face.rightEyeOpenProbability
                if (left == null || right == null) false
                else {
                    val closedNow = left < 0.30f && right < 0.30f
                    val openNow = left > 0.72f && right > 0.72f
                    if (closedNow) eyesWereClosed = true
                    eyesWereClosed && openNow
                }
            }
            Challenge.TURN_LEFT -> {
                val yaw = face.headEulerAngleY
                if (kotlin.math.abs(yaw) <= 10f) neutralHeadSeen = true
                neutralHeadSeen && yaw < -18f
            }
            Challenge.TURN_RIGHT -> {
                val yaw = face.headEulerAngleY
                if (kotlin.math.abs(yaw) <= 10f) neutralHeadSeen = true
                neutralHeadSeen && yaw > 18f
            }
        }

        if (passed && completed.compareAndSet(false, true)) {
            publish(next.copy(challengePassed = true, message = "Liveness action detected."))
        } else {
            publish(next.copy(message = challengeMessage(state.challenge)))
        }
    }

    private fun challengeMessage(challenge: Challenge): String = when (challenge) {
        Challenge.BLINK -> "Blink both eyes once"
        Challenge.TURN_LEFT -> "Slowly turn your head to the left"
        Challenge.TURN_RIGHT -> "Slowly turn your head to the right"
    }

    @Synchronized
    private fun publish(next: State) {
        state = next
        onState(next)
    }

    override fun close() {
        closed = true
        detector.close()
    }
}
