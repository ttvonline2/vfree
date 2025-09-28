package com.vfree.vcam.streaming

import android.util.Log
import kotlinx.coroutines.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.random.Random

class RTPStreamer(
    private val remoteAddress: String,
    private val remotePort: Int
) {
    companion object {
        private const val TAG = "RTPStreamer"
        
        // RTP Constants
        private const val RTP_VERSION = 2
        private const val RTP_PAYLOAD_TYPE_H264 = 96  // Dynamic payload type for H.264
        private const val RTP_HEADER_SIZE = 12
        private const val MAX_PACKET_SIZE = 1400  // Safe for most networks (1500 - IP/UDP headers)
        
        // H.264 NAL Unit Types
        private const val NAL_UNIT_TYPE_SPS = 7
        private const val NAL_UNIT_TYPE_PPS = 8
        private const val NAL_UNIT_TYPE_IDR = 5
        private const val NAL_UNIT_TYPE_NON_IDR = 1
        
        // FU-A Header constants
        private const val FU_A_TYPE = 28
        private const val FU_START_BIT = 0x80
        private const val FU_END_BIT = 0x40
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

    suspend fun initialize(): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                socket = DatagramSocket()
                socket?.connect(InetAddress.getByName(remoteAddress), remotePort)
                Log.d(TAG, "RTP streamer initialized: $remoteAddress:$remotePort")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize RTP streamer", e)
                false
            }
        }
    }

    fun start() {
        isStreaming = true
        Log.d(TAG, "RTP streaming started")
    }

    fun stop() {
        isStreaming = false
        Log.d(TAG, "RTP streaming stopped")
    }

    fun sendH264Data(data: ByteArray, isKeyFrame: Boolean) {
        if (!isStreaming || socket == null) return
        
        streamingScope.launch {
            try {
                val nalUnits = parseNalUnits(data)
                
                for (nalUnit in nalUnits) {
                    sendNalUnit(nalUnit, isKeyFrame)
                    updateTimestamp(nalUnit.size)
                }
                
                updateStats(data.size)
            } catch (e: Exception) {
                Log.e(TAG, "Error sending H.264 data", e)
            }
        }
    }

    private fun parseNalUnits(data: ByteArray): List<ByteArray> {
        val nalUnits = mutableListOf<ByteArray>()
        var start = 0
        
        // Look for start codes (0x000001 or 0x00000001)
        var i = 0
        while (i < data.size - 3) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                    // Found 4-byte start code
                    if (start < i) {
                        nalUnits.add(data.sliceArray(start until i))
                    }
                    start = i + 4
                    i += 4
                } else if (data[i + 2] == 1.toByte()) {
                    // Found 3-byte start code
                    if (start < i) {
                        nalUnits.add(data.sliceArray(start until i))
                    }
                    start = i + 3
                    i += 3
                } else {
                    i++
                }
            } else {
                i++
            }
        }
        
        // Add the last NAL unit
        if (start < data.size) {
            nalUnits.add(data.sliceArray(start until data.size))
        }
        
        return nalUnits
    }

    private suspend fun sendNalUnit(nalUnit: ByteArray, isKeyFrame: Boolean) {
        if (nalUnit.isEmpty()) return
        
        val nalType = nalUnit[0].toInt() and 0x1F
        
        // Small NAL units can be sent in a single packet
        if (nalUnit.size <= MAX_PACKET_SIZE - RTP_HEADER_SIZE) {
            sendSingleNalUnit(nalUnit, isKeyFrame)
        } else {
            // Large NAL units need fragmentation (FU-A)
            sendFragmentedNalUnit(nalUnit, isKeyFrame)
        }
    }

    private suspend fun sendSingleNalUnit(nalUnit: ByteArray, isKeyFrame: Boolean) {
        val packet = createRtpPacket(nalUnit, isKeyFrame, true)
        sendPacket(packet)
    }

    private suspend fun sendFragmentedNalUnit(nalUnit: ByteArray, isKeyFrame: Boolean) {
        val nalHeader = nalUnit[0]
        val nalType = nalHeader.toInt() and 0x1F
        val nalRef = nalHeader.toInt() and 0x60
        
        val payload = nalUnit.sliceArray(1 until nalUnit.size)
        val maxFragmentSize = MAX_PACKET_SIZE - RTP_HEADER_SIZE - 2 // 2 bytes for FU-A headers
        
        var offset = 0
        var isFirst = true
        
        while (offset < payload.size) {
            val fragmentSize = minOf(maxFragmentSize, payload.size - offset)
            val isLast = (offset + fragmentSize >= payload.size)
            
            // Create FU-A header
            val fuIndicator = (nalRef or FU_A_TYPE).toByte()
            val fuHeader = (nalType or 
                (if (isFirst) FU_START_BIT else 0) or 
                (if (isLast) FU_END_BIT else 0)).toByte()
            
            // Create fragment
            val fragment = ByteArray(2 + fragmentSize)
            fragment[0] = fuIndicator
            fragment[1] = fuHeader
            System.arraycopy(payload, offset, fragment, 2, fragmentSize)
            
            // Send fragment
            val packet = createRtpPacket(fragment, isKeyFrame, isLast)
            sendPacket(packet)
            
            offset += fragmentSize
            isFirst = false
        }
    }

    private fun createRtpPacket(payload: ByteArray, isKeyFrame: Boolean, isLastFragment: Boolean): ByteArray {
        val packet = ByteArray(RTP_HEADER_SIZE + payload.size)
        val buffer = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        
        // RTP Header
        // Version (2 bits) | Padding (1 bit) | Extension (1 bit) | CC (4 bits)
        buffer.put((RTP_VERSION shl 6).toByte())
        
        // Marker (1 bit) | Payload Type (7 bits)
        val marker = if (isLastFragment) 0x80 else 0x00
        buffer.put((marker or RTP_PAYLOAD_TYPE_H264).toByte())
        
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
            Log.e(TAG, "Error sending RTP packet", e)
        }
    }

    private fun updateTimestamp(nalUnitSize: Int) {
        // Use actual system time for ultra-low latency
        // Convert milliseconds to 90kHz clock (90 ticks per millisecond)
        val currentTime = System.currentTimeMillis()
        timestamp = (currentTime * 90) % (1L shl 32) // Keep within 32-bit range
    }

    private fun updateStats(bytesInFrame: Int) {
        bytesSent += bytesInFrame
        
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastStatsTime >= 5000) { // Log stats every 5 seconds
            val duration = (currentTime - lastStatsTime) / 1000.0
            val packetsPerSec = packetsSent / duration
            val bitsPerSec = (bytesSent * 8) / duration
            
            Log.d(TAG, "RTP Stats: ${packetsPerSec.toInt()} pps, ${(bitsPerSec / 1000).toInt()} kbps")
            
            packetsSent = 0
            bytesSent = 0
            lastStatsTime = currentTime
        }
    }

    fun sendSpsAndPps(spsData: ByteArray?, ppsData: ByteArray?) {
        if (!isStreaming) return
        
        streamingScope.launch {
            try {
                // Send SPS
                spsData?.let { sps ->
                    val spsNal = ByteArray(sps.size + 1)
                    spsNal[0] = (0x67).toByte() // SPS NAL header
                    System.arraycopy(sps, 0, spsNal, 1, sps.size)
                    sendNalUnit(spsNal, true)
                }
                
                // Send PPS
                ppsData?.let { pps ->
                    val ppsNal = ByteArray(pps.size + 1)
                    ppsNal[0] = (0x68).toByte() // PPS NAL header
                    System.arraycopy(pps, 0, ppsNal, 1, pps.size)
                    sendNalUnit(ppsNal, true)
                }
                
                Log.d(TAG, "SPS/PPS sent")
            } catch (e: Exception) {
                Log.e(TAG, "Error sending SPS/PPS", e)
            }
        }
    }

    fun release() {
        stop()
        streamingScope.cancel()
        
        try {
            socket?.close()
            socket = null
            Log.d(TAG, "RTP streamer released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing RTP streamer", e)
        }
    }

    // Get streaming statistics
    data class StreamingStats(
        val packetsPerSecond: Long,
        val bitsPerSecond: Long,
        val totalPacketsSent: Long,
        val totalBytesSent: Long
    )

    fun getStats(): StreamingStats {
        val currentTime = System.currentTimeMillis()
        val duration = max(1.00, (currentTime - lastStatsTime) / 1000.0)
        
        return StreamingStats(
            packetsPerSecond = (packetsSent / duration).toLong(),
            bitsPerSecond = ((bytesSent * 8) / duration).toLong(),
            totalPacketsSent = packetsSent,
            totalBytesSent = bytesSent
        )
    }
}