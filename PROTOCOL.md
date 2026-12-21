# PROTOCOL.md – BT04 Phát âm thanh trực tiếp (Nhóm 03)

## 1. Tham số nhóm

| Tham số | Giá trị |
|---|---|
| Địa chỉ nhóm multicast | `239.255.3.1` |
| Cổng multicast | `5030` (`5000 + 10 × 3`) |
| Cổng phản hồi unicast | `5031` (không dùng cho BT04) |
| Định danh gói | `M031` (4 byte ASCII `4D 30 33 31`) |
| TTL mặc định | `1` |
| Tỉ lệ mất gói kiểm thử | `5%` |
| Khung mặc định | `20 ms` |
| Kênh 1 / kênh 2 (nâng cao) | `239.255.3.1` / `239.255.3.2`, cùng cổng 5030 |
| Định dạng micro (`TargetDataLine`) | 16000 Hz, 16-bit, mono, 20 ms → 640 byte/khung |

Mọi số nguyên nhiều byte theo **thứ tự byte mạng (big-endian)**.
Mọi gói UDP bắt đầu bằng `M031` + 1 byte loại gói:

- `'F'` (`0x46`): gói mô tả định dạng âm thanh (FORMAT).
- `'D'` (`0x44`): gói dữ liệu âm thanh (DATA).

## 2. Định dạng gói tin

### 2.1. Gói FORMAT (`'F'`) – 15 byte

| Trường | Số byte | Kiểu | Ý nghĩa |
|---|---:|---|---|
| Định danh | 4 | ASCII | `M031` |
| Loại gói | 1 | byte | `'F'` = FORMAT |
| sampleRate | 4 | int (big-endian) | Tần số lấy mẫu (Hz), ví dụ 8000, 44100 |
| bitsPerSample | 2 | short | Số bit mẫu (luôn 16 sau khi chuẩn hóa) |
| channels | 2 | short | Số kênh (1 = mono, 2 = stereo) |
| frameMs | 2 | short | Độ dài mỗi khung (ms), mặc định 20 |

Sender gửi FORMAT ngay trước khung đầu tiên và lặp lại mỗi **1 giây** để máy vào giữa chừng tự cấu hình.

Kích thước một khung suy ra từ FORMAT:

```
frameBytes = sampleRate × frameMs / 1000 × channels × (bitsPerSample / 8)
```

- 8000 Hz, 16 bit, 1 kênh, 20 ms → `320` byte.
- 44100 Hz, 16 bit, 2 kênh, 20 ms → `3528` byte.

### 2.2. Gói DATA (`'D'`) – 17 + N byte

| Trường | Số byte | Kiểu | Ý nghĩa |
|---|---:|---|---|
| Định danh | 4 | ASCII | `M031` |
| Loại gói | 1 | byte | `'D'` = DATA |
| seq | 4 | int | Số thứ tự khung, bắt đầu 0, tăng dần theo từng khung (kể cả khi bị bỏ giả lập) |
| sendTimeMs | 8 | long | Thời điểm gửi `System.currentTimeMillis()` (ms) |
| payload | N | bytes | Mẫu PCM signed 16-bit little-endian, N = frameBytes |

- Tổng kích thước = `17 + N`.
- Khung 8000 Hz mono 20 ms: gói 337 byte.
- Khung 44100 Hz stereo 20 ms: gói 3545 byte (> MTU 1500 nên bị phân mảnh IP trên Ethernet; vẫn hoạt động trong LAN).

### 2.3. Kiểm tra và loại bỏ gói

Receiver bỏ gói và ghi log (có IP:port nguồn) khi:

- Không bắt đầu bằng `M031` (sai định danh).
- Loại gói không phải `'F'`/`'D'`.
- Gói FORMAT không đúng 15 byte hoặc có giá trị ≤ 0.
- Gói DATA không dài hơn 17 byte, hoặc độ dài payload ≠ `frameBytes` của FORMAT hiện tại.
- Chưa nhận được FORMAT thì DATA bị bỏ và đếm vào `chuaCoDinhDang`.

Khi nhận FORMAT khác với định dạng hiện tại, Receiver đóng/nhãn lại `SourceDataLine` theo định dạng mới và xoá bộ đệm cũ.

## 3. Sơ đồ thành phần và luồng

```
                 Mạng LAN (multicast 239.255.3.1:5030, TTL=1)
        +---------------------------------------------------------------+
        |                                                               |
        v                                                               v
+---------------------+                                    +---------------------+
|  Sender (máy A)     |                                    |  Receiver (máy B/C) |
|                     |                                    |                     |
|  Luồng chính        |                                    |  Luồng receiver-net |
|  - đọc khung WAV    |                                    |  - MulticastSocket  |
|  - đồng bộ nhịp     |                                    |    receive() 300ms  |
|    theo frameMs     |                                    |  - kiểm tra M031    |
|  - gửi FORMAT 1s/lần|                                    |  - FORMAT -> cấu    |
|  - gửi DATA (seq)   |                                    |    hình SourceData  |
|                     |                                    |  - DATA -> TreeMap  |
|  MulticastSocket    |                                    |    (jitter buffer)  |
|  setNetworkInterface|                                    |          |          |
|  setTimeToLive      |                                    |          v          |
+---------------------+                                    |  Luồng chính        |
                                                           |  (playoutLoop)      |
                                                           |  - chờ đủ jitterMs  |
                                                           |  - phát 1 khung mỗi |
                                                           |    frameMs theo seq |
                                                           |  - thiếu khung ->   |
                                                           |    lặp khung trước  |
                                                           |    hoặc im lặng     |
                                                           |  - SourceDataLine   |
                                                           |    -> loa           |
                                                           +---------------------+
```

- Mặc định chỉ có một chiều dữ liệu Sender → nhiều Receiver qua multicast; không dùng unicast (trừ tùy chọn `--unicast` bên dưới).
- Mỗi Receiver tự tính số gói mất dựa trên `seq`; Sender không cần ACK.
- **2 kênh**: mỗi kênh là một nhóm multicast riêng (`239.255.3.1` và `239.255.3.2`, cùng cổng 5030). Sender với 2 input chạy 1 luồng phát cho mỗi kênh (mỗi kênh có FORMAT/seq riêng). Receiver gõ số kênh + Enter: luồng nhận gọi `leaveGroup` nhóm cũ, `joinGroup` nhóm mới, xoá định dạng/bộ đệm và chờ FORMAT của kênh mới để cấu hình lại `SourceDataLine`.
- **Micro**: Sender với input `mic` đọc khung từ `TargetDataLine` (16 kHz, 16 bit, mono) và gửi qua cùng định dạng gói FORMAT/DATA; Receiver không cần biết nguồn là tệp hay micro.
- **Unicast tùy chọn (`--unicast ip:port,...`)**: khi có tùy chọn này, Sender gửi FORMAT/DATA bằng UDP unicast tới từng địa chỉ đích thay vì multicast (dùng khi máy nhận khác mạng với Sender, ví dụ qua Tailscale). Định dạng gói giữ nguyên `M031`; Receiver vẫn lắng nghe trên cổng 5030. Mặc định (không có `--unicast`) vẫn là multicast `239.255.3.1:5030`.

## 4. Thuật toán bên nhận

### 4.1. Jitter buffer và phát

1. Khi nhận DATA đầu tiên: `playStartNs = now + jitterMs`; bắt đầu nhận vào `TreeMap<Integer, Frame>` (sắp theo seq).
2. Tại `playStartNs`, nếu bộ đệm có nhiều hơn `jitterMs / frameMs` khung (do mở thiết bị âm thanh hoặc khởi động chậm), bỏ bớt các khung cũ nhất (`boQuaKhoiDong`) để bắt đầu gần live edge; `nextSeq = seq nhỏ nhất còn lại`.
3. Mỗi `frameMs` (lịch tuyệt đối từ `playStartNs`):
   - Nếu có khung `nextSeq` trong bộ đệm: phát, `nextSeq++`.
   - Nếu thiếu `nextSeq` nhưng bộ đệm đã có khung lớn hơn: coi `nextSeq` bị mất (`mat++`, `che++`), phát khung trước đó (nếu `--conceal on`) hoặc khung im lặng (nếu `off`), `nextSeq++`.
   - Nếu bộ đệm rỗng: phát im lặng, `rong++`, **không** tăng `nextSeq` (chờ khung tới).
4. Khung đến sau khi `seq` đã được phát (`seq < nextSeq`): bỏ, đếm `muon`.
5. Khung trùng `seq` đang nằm trong bộ đệm: đếm `trung`, không thêm.
6. Khung có `seq < maxSeq` (đến không đúng thứ tự): đếm `saiThuTu`.

### 4.2. Bộ đếm hiển thị mỗi giây và tổng kết

| Bộ đếm | Ý nghĩa |
|---|---|
| `nhan` | Số gói DATA hợp lệ nhận được (từ mạng/ứng dụng) |
| `phat` | Số khung đã ghi ra `SourceDataLine` |
| `mat` | Số khung thiếu tại thời điểm phát (có khung sau đến) |
| `saiThuTu` | Số gói DATA có `seq` nhỏ hơn `maxSeq` đã thấy |
| `muon` | Số gói đến sau slot phát của nó (bị bỏ) |
| `trung` | Số gói trùng `seq` còn trong bộ đệm |
| `saiDinhDanh` | Số gói bị loại (sai M031/loại/độ dài/giá trị) |
| `dem` | Mức bộ đệm hiện tại: `số khung × frameMs` (ms) |
| `rong` | Số slot phát khi bộ đệm rỗng (underrun) |
| `che` | Số khung được che lỗi (`mat` + khung bị bỏ giả lập) |
| `dropGiaLap` | Số gói DATA bị bỏ ngẫu nhiên do `--drop` (chỉ để kiểm thử) |
| `boQuaKhoiDong` | Số khung cũ bị bỏ khi bắt đầu phát để giữ đúng kích thước jitter |

## 5. Ghi chú mất gói

- Đề quy định tỉ lệ mất gói riêng 5%. Khi đo thực tế dùng **clumsy** (Windows) hoặc `tc netem` (Linux) ở tầng mạng; `--drop` của chương trình chỉ dùng để thử nhanh cơ chế che lỗi/jitter, không thay thế số liệu mạng thật (giống lưu ý trong tài liệu hướng dẫn mục 2.3).
- Tỉ lệ mất thực tế ước lượng từ số thứ tự: `(số gói gửi − số gói nhận hợp lệ) / số gói gửi` hoặc từ bộ đếm `mat`/`phat`.
