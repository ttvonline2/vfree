package com.vfree.vcam.camera

import android.content.Context
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

class CameraManager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner
) {
    companion object {
        private const val TAG = "CameraManager"
        
        // Standard resolutions for streaming
        val RESOLUTION_720P = Size(1280, 720)
        val RESOLUTION_1080P = Size(1920, 1080)
        val RESOLUTION_540P = Size(960, 540)
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    
    // Current settings
    private var currentResolution = RESOLUTION_720P
    private var currentFps = 30
    
    // Callback for encoded data
    private var onEncodedDataCallback: ((ByteArray, Boolean) -> Unit)? = null
    
    // Surface for MediaCodec encoder
    private var encoderSurface: Surface? = null

    private var previewView: androidx.camera.view.PreviewView? = null
    private var isStreamingActive = false

    fun initialize(onInitialized: (Boolean) -> Unit) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        
        cameraProviderFuture.addListener({
            try {
                cameraProvider = cameraProviderFuture.get()
                Log.d(TAG, "Camera provider initialized successfully")
                onInitialized(true)
            } catch (exception: Exception) {
                Log.e(TAG, "Camera provider initialization failed", exception)
                onInitialized(false)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun startPreview(previewView: androidx.camera.view.PreviewView) {
        val cameraProvider = this.cameraProvider ?: return
        
        this.previewView = previewView
        
        // Preview use case
        preview = Preview.Builder()
            .setTargetResolution(currentResolution)
            .build()
            .also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

        // Select back camera as default
        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

        try {
            // Unbind use cases before rebinding
            cameraProvider.unbindAll()

            // Bind use cases to camera
            camera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview
            )

            Log.d(TAG, "Camera preview started successfully")
        } catch (exc: Exception) {
            Log.e(TAG, "Use case binding failed", exc)
        }
    }

    fun startStreaming(surface: Surface) {
        val cameraProvider = this.cameraProvider ?: return
        
        encoderSurface = surface
        isStreamingActive = true
        
        // Create a streaming preview that feeds the encoder
        val streamingPreview = Preview.Builder()
            .setTargetResolution(currentResolution)
            .build()
            .also { previewUseCase ->
                // Set the surface provider to direct camera output to encoder
                previewUseCase.setSurfaceProvider { surfaceRequest ->
                    Log.d(TAG, "Providing encoder surface to camera: ${surfaceRequest.resolution}")
                    
                    // Provide the MediaCodec input surface directly to the camera
                    surfaceRequest.provideSurface(
                        surface,
                        ContextCompat.getMainExecutor(context)
                    ) { result ->
                        Log.d(TAG, "Surface provision result: $result")
                    }
                }
            }

        // Select back camera as default
        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

        try {
            // Unbind all previous use cases
            cameraProvider.unbindAll()
            
            // Create list of use cases
            val useCases = mutableListOf<UseCase>()
            
            // Add UI preview if available (for user to see camera)
            if (preview != null && previewView != null) {
                preview!!.setSurfaceProvider(previewView!!.surfaceProvider)
                useCases.add(preview!!)
                Log.d(TAG, "Added UI preview use case")
            }
            
            // Add streaming preview (for encoder)
            useCases.add(streamingPreview)

            // Bind both use cases to camera
            camera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                *useCases.toTypedArray()
            )

            Log.d(TAG, "Camera streaming started - direct surface connection to encoder with ${useCases.size} use cases")
        } catch (exc: Exception) {
            Log.e(TAG, "Streaming use case binding failed", exc)
        }
    }

    fun stopStreaming() {
        try {
            cameraProvider?.unbindAll()
            encoderSurface?.release()
            encoderSurface = null
            videoCapture = null
            Log.d(TAG, "Camera streaming stopped")
        } catch (exc: Exception) {
            Log.e(TAG, "Error stopping camera streaming", exc)
        }
    }

    fun setResolution(resolution: Size) {
        currentResolution = resolution
        Log.d(TAG, "Resolution changed to ${resolution.width}x${resolution.height}")
        // Restart streaming with new resolution if currently streaming
        encoderSurface?.let { surface ->
            stopStreaming()
            startStreaming(surface)
        }
    }

    fun setFrameRate(fps: Int) {
        currentFps = fps
        Log.d(TAG, "Frame rate changed to $fps fps")
    }

    fun getCurrentResolution(): Size = currentResolution
    fun getCurrentFrameRate(): Int = currentFps

    fun switchCamera() {
        // TODO: Implement camera switching between front and back
        Log.d(TAG, "Camera switching not yet implemented")
    }

    fun setFocus(x: Float, y: Float) {
        // TODO: Implement tap-to-focus
        Log.d(TAG, "Tap-to-focus not yet implemented")
    }

    fun setExposure(exposure: Int) {
        // TODO: Implement exposure control
        Log.d(TAG, "Exposure control not yet implemented")
    }

    fun release() {
        try {
            stopStreaming()
            cameraProvider?.unbindAll()
            cameraProvider = null
            camera = null
            preview = null
            Log.d(TAG, "Camera manager released")
        } catch (exc: Exception) {
            Log.e(TAG, "Error releasing camera manager", exc)
        }
    }
}