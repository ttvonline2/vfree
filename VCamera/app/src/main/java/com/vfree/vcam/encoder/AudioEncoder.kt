package com.vfree.vcam.encoder

import android.Manifest
import android.content.pm.PackageManager
import android.media.*
import android.media.MediaCodec.*
import android.util.Log
import androidx.core.app.ActivityCompat
import kotlinx.coroutines.*
import java.nio.ByteBuffer

class AudioEncoder(
    private val sampleRate: Int = 48000,
    private val channelCount: Int = 1,
    private val bitRate: Int = 128000,
    private val onEncodedData: (ByteArray, Long) -> Unit
) {
    companion object {
        private const val TAG = "AudioEncoder"
        private const val MIME_TYPE = MediaFormat.MIMETYPE_AUDIO_AAC
        private const val BUFFER_SIZE_MULTIPLIER = 4
    }

}