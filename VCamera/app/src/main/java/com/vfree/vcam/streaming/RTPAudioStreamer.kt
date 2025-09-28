package com.vfree.vcam.streaming

import android.util.Log
import kotlinx.coroutines.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.random.Random

class RTPAudioStreamer(
    private val remoteAddress: String,
    private val remotePort: Int
) {
    companion object {
        private const val TAG = "RTPAudioStreamer"
        
        // RTP Constants for Audio
        private const val RTP_VERSION = 2
        private const val RTP_PAYLOAD_TYPE_AAC = 97  // Dynamic payload type for AAC
        private const val RTP_HEADER_SIZE = 12
        private const val MAX_PACKET_SIZE = 1400
        
        // AAC specific constants
        private const val AAC_SAMPLE_RATE = 48000
        private const val AAC_SAMPLES_PER_FRAME = 1024
    }

    private var socket: DatagramSocket? = null
    private var isStreaming = false
    private var sequenceNumber: Int = Random.nextInt(0, 65536)
    private val ssrc: Int = Random.nextInt()
    private var timestamp: Long = 0
    private val streamingScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    // Statistics
    private var packetsSent = 0L
    private var bytesSent = 0L
    private var lastStatsTime = System.currentTimeMillis()

    fun initialize(): Boolean {
        try {
            socket = DatagramSocket()
            socket?.connect(InetAddress.getByName(remoteAddress), remotePort)
            Log.d(TAG, "RTP audio streamer initialized: $remoteAddress:$remotePort")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize RTP audio streamer", e)
            return false
        }
    }

    fun start() {
        isStreaming = true
        Log.d(TAG, "RTP audio streaming started")
    }

    fun stop() {
        isStreaming = false
        Log.d(TAG, "RTP audio streaming stopped")
    }

    fun sendAACData(data: ByteArray, presentationTimeUs: Long) {
        if (!isStreaming || socket == null || data.isEmpty()) return
        
        streamingScope.launch {
            try {
                sendAACFrame(data)
                updateTimestamp()
                updateStats(data.size)
            } catch (e: Exception) {
                Log.e(TAG, "Error sending AAC data", e)
            }
        }
    }

    private suspend fun sendAACFrame(aacData: ByteArray) {
        // For AAC over RTP, we need to add AAC-hbr (High Bit Rate) header
        // This is a simplified implementation - full RFC 3640 compliance would be more complex
        
        val payloadSize = aacData.size + 4 // 4 bytes for AAC-hbr headers
        
        if (payloadSize <= MAX_PACKET_SIZE - RTP_HEADER_SIZE) {
            // Single packet
            val payload = ByteArray(payloadSize)
            
            // AAC-hbr header (simplified)
            // AU-headers-length (16 bits) - length of AU-headers in bits
            payload[0] = 0x00
            payload[1] = 0x10 // 16 bits for one AU-header
            
            // AU-header (16 bits) - AU-size
            payload[2] = ((aacData.size shr 5) and 0xFF).toByte()
            payload[3] = ((aacData.size and 0x1F) shl 3).toByte()
            
            // AAC data
            System.arraycopy(aacData, 0, payload, 4, aacData.size)
            
            val packet = createRtpPacket(payload)
            sendPacket(packet)
        } else {
            Log.w(TAG, "AAC frame too large for single packet: ${aacData.size} bytes")
            // For large frames, we would need fragmentation (not implemented in this simple version)
        }
    }

    private fun createRtpPacket(payload: ByteArray): ByteArray {
        val packet = ByteArray(RTP_HEADER_SIZE + payload.size)
        val buffer = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        
        // RTP Header
        // Version (2 bits) | Padding (1 bit) | Extension (1 bit) | CC (4 bits)
        buffer.put((RTP_VERSION shl 6).toByte())
        
        // Marker (1 bit) | Payload Type (7 bits)
        // Marker bit is usually set for audio frames
        buffer.put((0x80 or RTP_PAYLOAD_TYPE_AAC).toByte())
        
        // Sequence Number (16 bits)
        buffer.putShort(sequenceNumber.toShort())
        sequenceNumber = (sequenceNumber + 1) % 65536
        
        // Timestamp (32 bits)
        buffer.putInt(timestamp.toInt())
        
        // SSRC (32 bits)
        buffer.putInt(ssrc)
        
        // Payload
        buffer.put(payload)
        
        return packet
    }

    private suspend fun sendPacket(packet: ByteArray) {
        try {
            val datagramPacket = DatagramPacket(packet, packet.size)
            socket?.send(datagramPacket)
            packetsSent++
        } catch (e: Exception) {
            Log.e(TAG, "Error sending RTP audio packet", e)
        }
    }

    private fun updateTimestamp() {
        // Update timestamp for AAC (samples per frame at sample rate)
        // For AAC: 1024 samples per frame at 48kHz
        timestamp += AAC_SAMPLES_PER_FRAME
    }

    private fun updateStats(bytesInFrame: Int) {
        bytesSent += bytesInFrame
        
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastStatsTime >= 5000) { // Log stats every 5 seconds
            val duration = (currentTime - lastStatsTime) / 1000.0
            val packetsPerSec = packetsSent / duration
            val bitsPerSec = (bytesSent * 8) / duration
            
            Log.d(TAG, "RTP Audio Stats: ${packetsPerSec.toInt()} pps, ${(bitsPerSec / 1000).toInt()} kbps")
            
            packetsSent = 0
            bytesSent = 0
            lastStatsTime = currentTime
        }
    }

    fun release() {
        stop()
        streamingScope.cancel()
        
        try {
            socket?.close()
            socket = null
            Log.d(TAG, "RTP audio streamer released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing RTP audio streamer", e)
        }
    }

    // Get streaming statistics
    data class AudioStreamingStats(
        val packetsPerSecond: Long,
        val bitsPerSecond: Long,
        val totalPacketsSent: Long,
        val totalBytesSent: Long
    )

    fun getStats(): AudioStreamingStats {
        val currentTime = System.currentTimeMillis()
        val duration = max(1.00, (currentTime - lastStatsTime) / 1000.0)
        
        return AudioStreamingStats(
            packetsPerSecond = (packetsSent / duration).toLong(),
            bitsPerSecond = ((bytesSent * 8) / duration).toLong(),
            totalPacketsSent = packetsSent,
            totalBytesSent = bytesSent
        )
    }
}