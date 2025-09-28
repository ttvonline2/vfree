package com.vfree.vcam.encoder

import android.media.*
import android.media.MediaCodec.*
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.*
import java.nio.ByteBuffer

class VideoEncoder(
    private val resolution: Size,
    private val frameRate: Int,
    private val bitRate: Int,
    private val onEncodedData: (ByteArray, Boolean) -> Unit
) {
    companion object {
        private const val TAG = "VideoEncoder"
        private const val MIME_TYPE = MediaFormat.MIMETYPE_VIDEO_AVC // H.264
        private const val I_FRAME_INTERVAL = 2 // seconds
        private const val COLOR_FORMAT = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        
        /**
         * Check if the device supports H.264 encoding (simplified check)
         */
        private fun checkCodecCapabilities(width: Int, height: Int, frameRate: Int, bitRate: Int): Boolean {
            // For now, assume basic H.264 support is available on all devices
            // This avoids complex API calls that might not be available on all Android versions
            return true
        }
    }

    private var mediaCodec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var isEncoding = false
    private var encodingJob: Job? = null
    
    // SPS and PPS data for RTP streaming
    private var spsData: ByteArray? = null
    private var ppsData: ByteArray? = null

    fun initialize(): Boolean {
        // Try advanced configuration first
        if (initializeWithConfiguration(true)) {
            Log.d(TAG, "Initialized with advanced configuration")
            return true
        }
        
        Log.w(TAG, "Advanced configuration failed, trying basic configuration")
        
        // Fallback to basic configuration
        if (initializeWithConfiguration(false)) {
            Log.d(TAG, "Initialized with basic configuration")
            return true
        }
        
        Log.e(TAG, "All configuration attempts failed")
        return false
    }
    
    private fun initializeWithConfiguration(useAdvancedFeatures: Boolean): Boolean {
        try {
            // Check codec capabilities first
            if (!checkCodecCapabilities(resolution.width, resolution.height, frameRate, bitRate)) {
                Log.w(TAG, "Codec capabilities check failed for ${resolution.width}x${resolution.height} @ ${frameRate}fps, ${bitRate}bps")
                if (useAdvancedFeatures) {
                    return false // Only fail on advanced features, let basic try with relaxed requirements
                }
            }
            
            // Create MediaCodec encoder
            mediaCodec = MediaCodec.createEncoderByType(MIME_TYPE)
            
            // Configure the codec
            val format = MediaFormat.createVideoFormat(MIME_TYPE, resolution.width, resolution.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FORMAT)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
                
                if (useAdvancedFeatures) {
                    // Advanced profile and level settings
                    try {
                        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                        setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
                        
                        // Ultra-low latency settings
                        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                        setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0) // No B-frames
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // More frequent I-frames for lower latency
                        
                        // Minimize buffering and delay
                        try {
                            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                            setInteger(MediaFormat.KEY_PRIORITY, 0) // Real-time priority
                            setInteger("prepend-sps-pps-to-idr-frames", 1) // Inline SPS/PPS
                            setInteger("repeat-previous-frame-after", 0) // No frame repetition
                            setInteger("drop-input-frames", 0) // Don't drop frames
                        } catch (e: Exception) {
                            Log.w(TAG, "Some low latency features not supported: ${e.message}")
                        }
                        
                        // Ultra-fast encoding preset
                        try {
                            setInteger("complexity", MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) // Fast encoding
                            setInteger("quality", 1) // Prioritize speed over quality
                        } catch (e: Exception) {
                            Log.w(TAG, "Quality/complexity settings not supported")
                        }
                        
                    } catch (e: Exception) {
                        Log.w(TAG, "Advanced features not supported: ${e.message}")
                        throw e // Re-throw to trigger fallback
                    }
                } else {
                    // Basic low-latency configuration
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                    Log.d(TAG, "Using basic low-latency codec configuration")
                }
            }

            mediaCodec!!.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = mediaCodec!!.createInputSurface()
            
            Log.d(TAG, "Video encoder initialized: ${resolution.width}x${resolution.height} @ ${frameRate}fps, ${bitRate}bps")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize video encoder with ${if (useAdvancedFeatures) "advanced" else "basic"} configuration: ${e.message}")
            cleanup()
            return false
        }
    }

    fun getInputSurface(): Surface? = inputSurface

    fun start() {
        if (isEncoding) return
        
        try {
            mediaCodec?.start()
            isEncoding = true
            
            // Start encoding in a coroutine
            encodingJob = CoroutineScope(Dispatchers.IO).launch {
                encode()
            }
            
            Log.d(TAG, "Video encoding started")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start video encoder", e)
        }
    }

    fun stop() {
        isEncoding = false
        encodingJob?.cancel()
        
        try {
            mediaCodec?.stop()
            Log.d(TAG, "Video encoding stopped")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping video encoder", e)
        }
    }

    fun release() {
        stop()
        
        try {
            inputSurface?.release()
            mediaCodec?.release()
            inputSurface = null
            mediaCodec = null
            Log.d(TAG, "Video encoder released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing video encoder", e)
        }
    }
    
    private fun cleanup() {
        try {
            inputSurface?.release()
            mediaCodec?.release()
            inputSurface = null
            mediaCodec = null
        } catch (e: Exception) {
            Log.e(TAG, "Error during cleanup", e)
        }
    }

    private suspend fun encode() {
        val bufferInfo = BufferInfo()
        val codec = mediaCodec ?: return

        while (isEncoding) {
            try {
                // Get output buffer with shorter timeout to avoid blocking
                val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, 100) // 100ms timeout

                when {
                    outputBufferIndex == INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        Log.d(TAG, "Output format changed: $format")
                        extractSpsAndPps(format)
                    }
                    
                    outputBufferIndex == INFO_TRY_AGAIN_LATER -> {
                        // No output available yet - this is normal
                        kotlinx.coroutines.delay(10) // Small delay to prevent busy-waiting
                        continue
                    }
                    
                    outputBufferIndex >= 0 -> {
                        val outputBuffer = codec.getOutputBuffer(outputBufferIndex)
                        
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            // Check if this is a keyframe
                            val isKeyFrame = (bufferInfo.flags and BUFFER_FLAG_KEY_FRAME) != 0
                            
                            // Copy buffer data
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val data = ByteArray(bufferInfo.size)
                            outputBuffer.get(data)
                            
                            // Send encoded data
                            onEncodedData(data, isKeyFrame)
                            
                            if (isKeyFrame) {
                                Log.d(TAG, "Keyframe encoded, size: ${data.size}")
                            }
                        }
                        
                        // Release the output buffer
                        codec.releaseOutputBuffer(outputBufferIndex, false)
                    }
                }
                
                // Check for end of stream
                if ((bufferInfo.flags and BUFFER_FLAG_END_OF_STREAM) != 0) {
                    Log.d(TAG, "End of stream reached")
                    break
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "Error during encoding", e)
                break
            }
        }
    }

    private fun extractSpsAndPps(format: MediaFormat) {
        try {
            val csd0 = format.getByteBuffer("csd-0") // Contains SPS and PPS
            if (csd0 != null) {
                val data = ByteArray(csd0.remaining())
                csd0.get(data)
                
                // Parse SPS and PPS from csd-0
                // Format: [00 00 00 01] SPS [00 00 00 01] PPS
                val startCodes = mutableListOf<Int>()
                for (i in 0 until data.size - 3) {
                    if (data[i] == 0.toByte() && data[i + 1] == 0.toByte() && 
                        data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                        startCodes.add(i)
                    }
                }
                
                if (startCodes.size >= 2) {
                    // Extract SPS (between first and second start code)
                    val spsStart = startCodes[0] + 4
                    val spsEnd = startCodes[1]
                    spsData = data.sliceArray(spsStart until spsEnd)
                    
                    // Extract PPS (from second start code to end)
                    val ppsStart = startCodes[1] + 4
                    ppsData = data.sliceArray(ppsStart until data.size)
                    
                    Log.d(TAG, "Extracted SPS (${spsData?.size} bytes) and PPS (${ppsData?.size} bytes)")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract SPS/PPS", e)
        }
    }

    fun getSpsData(): ByteArray? = spsData
    fun getPpsData(): ByteArray? = ppsData

    // Utility method to request keyframe
    fun requestKeyFrame() {
        try {
            val params = Bundle()
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            mediaCodec?.setParameters(params)
            Log.d(TAG, "Keyframe requested")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to request keyframe", e)
        }
    }

    // Dynamic bitrate adjustment
    fun setBitrate(newBitrate: Int) {
        try {
            val params = Bundle()
            params.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, newBitrate)
            mediaCodec?.setParameters(params)
            Log.d(TAG, "Bitrate changed to $newBitrate")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to change bitrate", e)
        }
    }
}