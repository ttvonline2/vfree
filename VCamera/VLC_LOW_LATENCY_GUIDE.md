# VLC Low Latency Configuration for Android Stream

## 🎥 Hướng dẫn giảm độ trễ khi xem stream RTP với VLC

### 1. Cài đặt VLC cho Low Latency

Mở VLC > Tools > Preferences (hoặc Ctrl+P)

#### **Cài đặt cơ bản:**
- Show settings: "All" (ở góc trái dưới)
- Input/Codecs:
  - File caching (ms): **0**
  - Live capture caching (ms): **0**
  - Network caching (ms): **0**
  - Disc caching (ms): **0**

#### **Advanced Settings:**
- Input/Codecs > Demuxers > RTP/RTSP:
  - RTP/RTSP timeout (seconds): **1**
  - Maximum RTP sources: **16**

- Video:
  - Enable video: **✓**
  - Skip frames: **✓** (để tránh tích lũy delay)
  - Skip late frames: **✓**

### 2. Command Line VLC (Recommended)

Thay vì mở file SDP trong VLC GUI, sử dụng command line:

```bash
# Windows
vlc.exe --intf dummy --extraintf http --network-caching=0 --clock-jitter=0 --clock-synchro=0 vlc_low_latency.sdp

# Linux/Mac
vlc --intf dummy --extraintf http --network-caching=0 --clock-jitter=0 --clock-synchro=0 vlc_low_latency.sdp
```

### 3. Tùy chọn Command Line chi tiết:

```bash
vlc --network-caching=0 \
    --file-caching=0 \
    --live-caching=0 \
    --sout-rtp-caching=0 \
    --clock-jitter=0 \
    --clock-synchro=0 \
    --drop-late-frames \
    --skip-frames \
    --avcodec-skip-frame=0 \
    --avcodec-skip-idct=0 \
    --no-audio \
    vlc_low_latency.sdp
```

### 4. Alternative: FFplay (Thậm chí nhanh hơn VLC)

```bash
ffplay -fflags nobuffer -flags low_delay -framedrop -probesize 32 -analyzeduration 0 vlc_low_latency.sdp
```

### 5. Troubleshooting

**Nếu vẫn bị trễ:**

1. **Kiểm tra network:** `ping 192.168.1.52`
2. **Thử port khác:** Đổi từ 5004 sang 5006, 5008
3. **Sử dụng UDP thay vì TCP**
4. **Tắt firewall tạm thời**
5. **Sử dụng Ethernet thay vì WiFi**

**Để tránh cache khi stop/play:**
- Trong VLC: Media > Open Network Stream
- Nhập: `rtp://192.168.1.52:5004`
- Tick "Show more options"
- Caching: **0ms**

### 6. Kiểm tra kết nối

Test với Wireshark hoặc tcpdump:
```bash
tcpdump -i any -n port 5004
```

### 7. Cài đặt Android App

Trong app, đảm bảo:
- Bitrate: 1000-2500 kbps (không quá cao)
- FPS: 30 (ổn định)
- Resolution: 720p (cân bằng chất lượng/tốc độ)
- Server IP: đúng địa chỉ máy chạy VLC