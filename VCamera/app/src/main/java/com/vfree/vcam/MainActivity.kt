package com.vfree.vcam

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vfree.vcam.camera.CameraManager
import com.vfree.vcam.encoder.VideoEncoder
import com.vfree.vcam.streaming.RTPStreamer
import com.vfree.vcam.ui.theme.VCameraTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var cameraManager: CameraManager
    private var videoEncoder: VideoEncoder? = null
    private var rtpStreamer: RTPStreamer? = null
    private var previewView: PreviewView? = null
    private val TAG = "TanVangMainActivity"
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.values.all { it }
        if (granted) {
            initializeCamera()
        } else {
            Toast.makeText(this, "Camera and audio permissions are required", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        setContent {
            VCameraTheme {
                VCameraApp()
            }
        }
        
        checkPermissions()
    }

    private fun checkPermissions() {
        val permissions = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.INTERNET
        )
        
        val missingPermissions = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        
        if (missingPermissions.isNotEmpty()) {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        } else {
            initializeCamera()
        }
    }

    private fun initializeCamera() {
        cameraManager = CameraManager(this, this)
        cameraManager.initialize { success ->
            if (success) {
                // Start preview after successful initialization
                previewView?.let { previewView ->
                    cameraManager.startPreview(previewView)
                    Log.d(TAG, "Camera preview started after initialization")
                }
            } else {
                Toast.makeText(this, "Failed to initialize camera", Toast.LENGTH_LONG).show()
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun VCameraApp() {
        var isStreaming by remember { mutableStateOf(false) }
        var serverIp by remember { mutableStateOf("192.168.1.52") }
        var serverPort by remember { mutableStateOf("5004") }
        var resolution by remember { mutableStateOf("720p") }
        var frameRate by remember { mutableStateOf("30") }
        var bitRate by remember { mutableStateOf("2500") }
        var streamingStats by remember { mutableStateOf("Not streaming") }
        
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Camera Preview
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
            ) {
                AndroidView(
                    factory = { context ->
                        PreviewView(context).also { view ->
                            previewView = view
                            // Try to start preview if camera is already initialized
                            if (::cameraManager.isInitialized) {
                                try {
                                    cameraManager.startPreview(view)
                                    Log.d(TAG, "Camera preview started from AndroidView")
                                } catch (e: Exception) {
                                    Log.e(TAG, "Failed to start preview from AndroidView", e)
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            
            // Network Configuration
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Network Configuration", style = MaterialTheme.typography.titleMedium)
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = serverIp,
                            onValueChange = { serverIp = it },
                            label = { Text("Server IP") },
                            modifier = Modifier.weight(2f),
                            enabled = !isStreaming
                        )
                        
                        OutlinedTextField(
                            value = serverPort,
                            onValueChange = { serverPort = it },
                            label = { Text("Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            enabled = !isStreaming
                        )
                    }
                }
            }
            
            // Video Settings
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Video Settings", style = MaterialTheme.typography.titleMedium)
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Resolution Dropdown
                        var resolutionExpanded by remember { mutableStateOf(false) }
                        
                        ExposedDropdownMenuBox(
                            expanded = resolutionExpanded,
                            onExpandedChange = { resolutionExpanded = !resolutionExpanded },
                            modifier = Modifier.weight(1f)
                        ) {
                            OutlinedTextField(
                                value = resolution,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Resolution") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = resolutionExpanded) },
                                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                                modifier = Modifier.menuAnchor(),
                                enabled = !isStreaming
                            )
                            
                            ExposedDropdownMenu(
                                expanded = resolutionExpanded,
                                onDismissRequest = { resolutionExpanded = false }
                            ) {
                                listOf("540p", "720p", "1080p").forEach { res ->
                                    DropdownMenuItem(
                                        text = { Text(res) },
                                        onClick = {
                                            resolution = res
                                            resolutionExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        
                        OutlinedTextField(
                            value = frameRate,
                            onValueChange = { frameRate = it },
                            label = { Text("FPS") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            enabled = !isStreaming
                        )
                        
                        OutlinedTextField(
                            value = bitRate,
                            onValueChange = { bitRate = it },
                            label = { Text("Bitrate (kbps)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            enabled = !isStreaming
                        )
                    }
                }
            }
            
            // Control Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(
                    onClick = {
                        if (isStreaming) {
                            stopStreaming()
                        } else {
                            startStreaming(serverIp, serverPort, resolution, frameRate, bitRate)
                        }
                        isStreaming = !isStreaming
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isStreaming) "Stop Streaming" else "Start Streaming")
                }
                
                if (isStreaming) {
                    Button(
                        onClick = { requestKeyFrame() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Request Keyframe")
                    }
                }
            }
            
            // Statistics
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text("Statistics", style = MaterialTheme.typography.titleMedium)
                    Text(streamingStats, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        
        // Update stats periodically when streaming
        LaunchedEffect(isStreaming) {
            while (isStreaming) {
                kotlinx.coroutines.delay(10)
                updateStats { stats ->
                    streamingStats = stats
                }
            }
        }
    }

    private fun startStreaming(ip: String, port: String, res: String, fps: String, bitrate: String) {
        lifecycleScope.launch {
            try {
                val resolution = when (res) {
                    "540p" -> Size(960, 540)
                    "720p" -> Size(1280, 720)
                    "1080p" -> Size(1920, 1080)
                    else -> Size(1280, 720)
                }
                
                val frameRateInt = fps.toIntOrNull() ?: 30
                val bitRateInt = (bitrate.toIntOrNull() ?: 2500) * 1000 // Convert to bps
                
                // Initialize RTP streamer
                rtpStreamer = RTPStreamer(ip, port.toIntOrNull() ?: 5004)
                if (!rtpStreamer!!.initialize()) {
                    Toast.makeText(this@MainActivity, "Failed to initialize RTP streamer", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                
                // Initialize video encoder
                videoEncoder = VideoEncoder(resolution, frameRateInt, bitRateInt) { data, isKeyFrame ->
                    rtpStreamer?.sendH264Data(data, isKeyFrame)
                }
                
                if (!videoEncoder!!.initialize()) {
                    Toast.makeText(this@MainActivity, "Failed to initialize video encoder", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                
                // Start streaming
                val surface = videoEncoder!!.getInputSurface()
                if (surface != null && ::cameraManager.isInitialized) {
                    cameraManager.startStreaming(surface)
                    videoEncoder!!.start()
                    rtpStreamer!!.start()
                    
                    // Send SPS/PPS data
                    kotlinx.coroutines.delay(10) // Wait for encoder to be ready
                    rtpStreamer!!.sendSpsAndPps(
                        videoEncoder!!.getSpsData(),
                        videoEncoder!!.getPpsData()
                    )
                    Log.d(TAG, "SPS and PPS sent")
                    Toast.makeText(this@MainActivity, "Streaming started", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Error starting stream: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun stopStreaming() {
        videoEncoder?.release()
        rtpStreamer?.release()
        cameraManager.stopStreaming()
        
        videoEncoder = null
        rtpStreamer = null
        
        Toast.makeText(this, "Streaming stopped", Toast.LENGTH_SHORT).show()
    }

    private fun requestKeyFrame() {
        videoEncoder?.requestKeyFrame()
    }

    private fun updateStats(callback: (String) -> Unit) {
        val stats = rtpStreamer?.getStats()
        if (stats != null) {
            val statsText = """
                Packets/sec: ${stats.packetsPerSecond}
                Bitrate: ${stats.bitsPerSecond / 1000} kbps
                Total packets: ${stats.totalPacketsSent}
                Total bytes: ${stats.totalBytesSent / 1024} KB
            """.trimIndent()
            callback(statsText)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        videoEncoder?.release()
        rtpStreamer?.release()
        if (::cameraManager.isInitialized) {
            cameraManager.release()
        }
    }
}