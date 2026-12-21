# PROTOCOL.md – BT04 Phát âm thanh trực tiếp (Nhóm 03)

Tài liệu mô tả tham số nhóm, định dạng gói tin và luồng xử lý của chương trình. Mã nguồn chỉ dùng thư viện chuẩn JDK 11 (`MulticastSocket`, `DatagramSocket`, `DatagramPacket`); không dùng VPN hay thư viện mạng ngoài.

## 1. Tham số nhóm

| Tham số | Giá trị |
|---|---|
| Địa chỉ nhóm multicast | `239.255.3.1` |
| Cổng multicast / Relay | `5030` (`5000 + 10 × 3`) |
| Cổng phản hồi unicast | `5031` (BT04 không dùng) |
| Định danh gói | `M031` (4 byte ASCII `4D 30 33 31`) |
| TTL mặc định | `1` |
| Tỉ lệ mất gói kiểm thử | `5%` |
| Khung mặc định | `20 ms` |
| Kênh 1 / kênh 2 (nâng cao) | `239.255.3.1` / `239.255.3.2`, cùng cổng 5030 |
| Định dạng micro (`TargetDataLine`) | 16000 Hz, 16-bit, mono, 20 ms → 640 byte/khung |
| Chu kỳ REGISTER | `2000 ms` |
| Hết hạn đăng ký tại Relay | `8000 ms` |

Mọi số nguyên nhiều byte theo **thứ tự byte mạng (big-endian)**. Mọi gói UDP bắt đầu bằng `M031` + 1 byte loại gói:

- `'F'` (`0x46`): FORMAT, mô tả định dạng âm thanh.
- `'D'` (`0x44`): DATA, một khung PCM.
- `'R'` (`0x52`): REGISTER, đăng ký với Relay.
- `'A'` (`0x41`): ACK, Relay trả lời đăng ký.

## 2. Định dạng gói âm thanh

### 2.1. FORMAT (`'F'`) – 15 byte

| Trường | Số byte | Kiểu | Ý nghĩa |
|---|---:|---|---|
| Định danh | 4 | ASCII | `M031` |
| Loại gói | 1 | byte | `'F'` |
| sampleRate | 4 | int | Tần số lấy mẫu (Hz), ví dụ 8000, 11025, 22050, 44100 |
| bitsPerSample | 2 | short | Số bit mẫu (sau chuẩn hóa là 16) |
| channels | 2 | short | Số kênh (1 = mono, 2 = stereo) |
| frameMs | 2 | short | Độ dài mỗi khung (ms), mặc định 20 |

Sender gửi FORMAT ngay trước khung đầu tiên và lặp lại mỗi 1 giây (kể cả khi đang phát đều) để máy nhận vào giữa chừng tự cấu hình.

Kích thước một khung:

```
frameBytes = sampleRate × frameMs / 1000 × channels × (bitsPerSample / 8)
```

- 8000 Hz, 16 bit, mono, 20 ms → 320 byte; gói DATA 337 byte.
- 22050 Hz, 16 bit, mono, 20 ms → 882 byte; gói DATA 899 byte.
- 44100 Hz, 16 bit, stereo, 20 ms → 3528 byte; gói DATA 3545 byte (> MTU Ethernet 1500 nên bị phân mảnh IP; vẫn hoạt động).

### 2.2. DATA (`'D'`) – 17 + N byte

| Trường | Số byte | Kiểu | Ý nghĩa |
|---|---:|---|---|
| Định danh | 4 | ASCII | `M031` |
| Loại gói | 1 | byte | `'D'` |
| seq | 4 | int | Số thứ tự khung, bắt đầu 0, tăng dần theo từng khung (kể cả khi bị bỏ giả lập) |
| sendTimeMs | 8 | long | Thời điểm gửi `System.currentTimeMillis()` (ms) |
| payload | N | bytes | Mẫu PCM signed 16-bit little-endian, N = frameBytes |

### 2.3. Kiểm tra và loại bỏ gói

Receiver bỏ gói và ghi log (có IP:port nguồn) khi:

- Không bắt đầu bằng `M031`.
- Loại gói không phải `'F'`/`'D'` (khi đang nhận âm thanh; ACK Relay được xử lý riêng).
- FORMAT không đúng 15 byte hoặc có trường ≤ 0.
- DATA không dài hơn 17 byte hoặc độ dài payload khác `frameBytes()` của FORMAT hiện tại.
- Chưa nhận FORMAT thì DATA bị bỏ và đếm `chuaCoDinhDang`.

Khi nhận FORMAT khác định dạng hiện tại, Receiver đóng/nhãn lại `SourceDataLine`, xoá bộ đệm cũ và đặt lại lịch phát.

## 3. Định dạng gói điều khiển Relay

Relay là máy chủ UDP chuyển tiếp để các máy ở mạng khác nhau (sau NAT) nhận được radio mà không cần VPN hay mở cổng trên máy khách. Sender/Receiver đăng ký bằng REGISTER từ **cùng socket UDP** sẽ dùng để gửi/nhận âm thanh; Relay ghi nhớ địa chỉ IP:cổng nguồn đã được NAT ánh xạ và gửi ACK/gói âm thanh về địa chỉ đó.

### 3.1. REGISTER (`'R'`) – 8 + R byte

| Trường | Số byte | Kiểu | Ý nghĩa |
|---|---:|---|---|
| Định danh | 4 | ASCII | `M031` |
| Loại gói | 1 | byte | `'R'` |
| role | 1 | byte | `'S'` = Sender (character `0x53`), `'C'` = Receiver (`0x43`) |
| channel | 1 | unsigned | 1 hoặc 2 |
| roomLen | 1 | unsigned | Độ dài tên phòng (byte UTF-8), 1..32 |
| room | R | ASCII/UTF-8 | Tên phòng; chỉ cho phép `a-z A-Z 0-9 _ . -` |

Ví dụ phòng mặc định `bt04-nhom03` (11 byte) → gói 19 byte. Phòng `bai08-nhom03` (12 byte) → gói 20 byte. Sender và Receiver gửi REGISTER lặp lại mỗi 2 giây; Sender dùng một REGISTER cho mỗi kênh đang phát.

### 3.2. ACK (`'A'`) – 9 + R byte

| Trường | Số byte | Kiểu | Ý nghĩa |
|---|---:|---|---|
| Định danh | 4 | ASCII | `M031` |
| Loại gói | 1 | byte | `'A'` |
| status | 1 | byte | `0` = đăng ký thành công; khác 0 = bị từ chối |
| receivers | 1 | unsigned | Số Receiver đang hoạt động trong cùng `(room, channel)` (bão hòa 255) |
| channel | 1 | unsigned | Kênh 1/2 |
| roomLen | 1 | unsigned | Độ dài tên phòng |
| room | R | ASCII/UTF-8 | Tên phòng (để đối chiếu với gói đã gửi) |

Ví dụ phòng `bt04-nhom03` → ACK 20 byte. Relay trả ACK ngay sau khi nhận REGISTER hợp lệ. Receiver kiểm tra ACK cùng kênh + cùng phòng và từ đúng IP:cổng Relay mới chấp nhận; Sender cũng vậy và in khi số máy nhận thay đổi. Gói ACK đến từ nơi khác bị bỏ.

### 3.3. Chuyển tiếp âm thanh

Relay lưu:

- `senders`: địa chỉ nguồn → `(room, channel)` của Sender đã REGISTER.
- `channels[(room, channel)]`: tập địa chỉ nguồn của các Receiver đã REGISTER và thời điểm xuất hiện gần nhất.

Khi nhận gói `'F'`/`'D'`:

1. Nguồn phải có trong `senders`; nếu không, bỏ và tăng `unknown_sender`.
2. Bỏ qua Receiver đã quá hạn 8 s; nếu không còn Receiver nào, tăng `no_receiver` và không chuyển.
3. Ngược lại, gửi nguyên payload (không sửa byte nào) bằng UDP unicast tới từng Receiver trong cùng `(room, channel)`, mỗi Receiver một bản. Tăng `forwarded_packets` (gói vào), `forwarded_copies` (số bản đã gửi đi), `forwarded_bytes` (tổng byte các bản đã gửi).

REGISTER của cùng một địa chỉ nguồn sẽ thay đổi vai trò/cũ đi trước khi ghi nhận mới. Gói ACK hoặc loại gói khác gửi tới Relay bị bỏ (`invalid`). Mỗi gói `'F'`/`'D'` Relay nhận được tính một lần `audio_in` (gồm cả FORMAT). Muốn nhận gói từ Sender, Receiver phải REGISTER trước (trong vòng tối đa 8 s); ngược lại Sender cũng cần REGISTER để Relay biết đường đi.

Hệ quả: bản thân Sender không cần biết IP của Receiver; Receiver không cần biết IP của Sender; cả hai chỉ cần IP:cổng công khai của Relay. Khi Sender ở mạng khác, gói tới Relay rồi được nhân bản tại Relay tới từng máy nhận (khác với multicast trong LAN, nơi router multicast nhân bản; và khác `--unicast` trực tiếp, nơi Sender tự nhân bản tới từng đích).

Giới hạn học tập: chưa có TLS/DTLS, xác thực hay mã hóa; tên phòng chỉ là khoá định tuyến. Không dùng cho dữ liệu nhạy cảm trên mạng công cộng.

## 4. Sơ đồ thành phần và luồng

### 4.1. Relay công khai – mô hình demo 3 máy ở 3 mạng

```
  R1 Sender (mạng trường)              R3 Receiver (mạng nhà)
  IP LAN A, sau NAT                     IP LAN B, sau NAT
       |  REGISTER(S)+FORMAT/DATA             ^  REGISTER(C) / ACK
       |  từ UDP socket cổng động             |  /FORMAT/DATA
       v                                       |
  +---------------------------------------------------+
  |  RelayServer (IP công khai <RELAY_IP>:5030)       |
  |  - học địa chỉ nguồn sau NAT từ REGISTER          |
  |  - channels[(room,channel)] -> R3, R4             |
  |  - nhân bản FORMAT/DATA tới từng Receiver          |
  +---------------------------------------------------+
       ^                                       |
       |  REGISTER(C) / ACK                    v
       |  /FORMAT/DATA                  R4 Receiver (hotspot)
   R1 gửi âm thanh lên Relay            IP LAN C, sau NAT
```

Lệnh minh hoạ: `relay --port 5030`; `recv --relay <RELAY_IP>:5030 --room <room> --channel 1`; `send file.wav --relay <RELAY_IP>:5030 --room <room> --loop`.

### 4.2. Multicast LAN (mặc định khi không có `--relay`/`--direct`/`--unicast`)

```
                    Mạng LAN (multicast 239.255.3.1:5030, TTL=1)
             +-----------------------------------------------------+
             |                                                     |
             v                                                     v
   +---------------------+                             +---------------------+
   |  Sender             |                             |  Receiver           |
   |  - đọc WAV/mic      |                             |  - MulticastSocket   |
   |  - chia khung 20ms  |                             |    receive() 300ms   |
   |  - FORMAT mỗi 1s    |                             |  - kiểm tra M031     |
   |  - DATA(seq)        |                             |  - FORMAT -> cấu hình|
   |  MulticastSocket    |                             |    SourceDataLine    |
   |  setNetworkInterface|                             |  - DATA -> TreeMap   |
   |  setTimeToLive      |                             |    (jitter buffer)   |
   +---------------------+                             |  - playoutLoop mỗi   |
                                                       |    frameMs           |
                                                       |  - thiếu khung: lặp  |
                                                       |    khung trước hoặc  |
                                                       |    im lặng           |
                                                       |  - SourceDataLine    |
                                                       +---------------------+
```

### 4.3. Hai chế độ unicast khác

- **Qua Relay** (`send --relay ...`, `recv --relay ...`): mô tả ở mục 3; Sender gửi tới Relay, Receiver nhận trên socket nội bộ đã đăng ký. Hỗ trợ 2 kênh: Sender phát kênh 1/2 bằng 1/2 input, mỗi kênh REGISTER riêng; Receiver chọn kênh và chuyển kênh khi đang chạy (REGISTER lại kênh mới).
- **Trực tiếp** (`send --unicast ip:port,...`, `recv --direct --port <n>`): Sender nhân bản mỗi FORMAT/DATA tới từng đích; Receiver bind cố định `<n>` (các Receiver trên cùng máy phải khác cổng, ví dụ 5030 và 5031). Chỉ 1 kênh. Không có đăng ký/ACK; máy nhận phải có địa chỉ để Sender gửi tới được.
- Mặc định (không có tùy chọn nào) vẫn là multicast LAN như mục 4.2. Sender không trộn hai chế độ; `--relay` và `--unicast` loại trừ nhau. Receiver `--relay` và `--direct` loại trừ nhau.

### 4.4. Kênh, micro, chuyển kênh

- **2 kênh**: mỗi kênh là một nhóm multicast riêng (`239.255.3.1`, `239.255.3.2` cùng cổng 5030), hoặc một `(room, channel)` riêng khi dùng Relay. Sender với 2 input chạy một luồng phát cho mỗi kênh (mỗi kênh có FORMAT/seq riêng, cùng một tiến trình).
- **Micro**: input `mic` đọc `TargetDataLine` 16 kHz/16-bit/mono, chia khung; gửi bằng cùng FORMAT/DATA; Receiver không cần biết nguồn là tệp hay micro.
- **Chuyển kênh**: Receiver gõ `1`/`2` + Enter (hoặc `--switch kênh@giây`). Luồng mạng đang chặn `receive()` sẽ thấy cờ yêu cầu, tự `leaveGroup` nhóm cũ (multicast) hoặc đổi kênh REGISTER (relay), xoá FORMAT/bộ đệm và chờ FORMAT mới để cấu hình lại thiết bị phát.

## 5. Thuật toán bên nhận

### 5.1. Jitter buffer và phát

1. Khi nhận DATA đầu tiên (sau khi có FORMAT): `playStartNs = now + jitterMs`; bắt đầu đưa các khung vào `TreeMap<Integer, Frame>` (sắp theo seq).
2. Tại `playStartNs`, nếu bộ đệm có nhiều hơn `jitterMs / frameMs` khung (do mở thiết bị âm thanh hoặc khởi động chậm), bỏ bớt các khung cũ nhất (`boQuaKhoiDong`) để bắt đầu gần live edge; `nextSeq` là seq nhỏ nhất còn lại.
3. Mỗi `frameMs` (lịch tuyệt đối từ `playStartNs`):
   - Có khung `nextSeq` trong bộ đệm: phát, `nextSeq++`.
   - Thiếu `nextSeq` nhưng bộ đệm đã có khung lớn hơn: coi `nextSeq` bị mất (`mat++`, `che++`), phát khung trước đó (nếu `--conceal on`) hoặc im lặng (`off`), `nextSeq++`.
   - Bộ đệm rỗng: phát im lặng, `rong++`, **không** tăng `nextSeq` (chờ khung tới).
4. Khung đến sau khi `seq` đã được phát (`seq < nextSeq`): bỏ, đếm `muon`.
5. Khung trùng `seq` đang nằm trong bộ đệm: đếm `trung`, không thêm.
6. Khung có `seq < maxSeq` (đến không đúng thứ tự): đếm `saiThuTu`.

### 5.2. Bộ đếm hiển thị và tổng kết

| Bộ đếm | Ý nghĩa |
|---|---|
| `nhan` | Số gói DATA hợp lệ nhận được |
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

### 5.3. Bộ đếm Relay (log/CSV mỗi giây)

| Trường CSV | Ý nghĩa |
|---|---|
| `active_senders`, `active_receivers` | Số endpoint Sender/Receiver còn hạn đăng ký tại thời điểm in |
| `register_sender`, `register_receiver` | Tổng số REGISTER hợp lệ đã nhận theo vai trò |
| `audio_in` | Tổng gói FORMAT/DATA nhận từ Sender đã đăng ký |
| `forwarded_packets` | Số gói âm thanh đã chuyển tiếp (đếm một lần mỗi gói vào, dù có nhiều Receiver) |
| `forwarded_copies` | Tổng số bản copy đã gửi đi (bằng tổng số Receiver đã chuyển tới cho mỗi gói) |
| `forwarded_bytes` | Tổng byte đã gửi đi (payload × số copy) |
| `no_receiver` | Số gói âm thanh không có Receiver hoạt động |
| `unknown_sender` | Số gói âm thanh từ địa chỉ chưa REGISTER vai trò Sender |
| `invalid` | Số gói sai định danh/định dạng hoặc không được phép |

## 6. Ghi chú mất gói và kiểm thử

- Đề quy định tỉ lệ mất gói riêng 5%. Khi đo thực tế dùng **clumsy** (Windows) hoặc `tc netem`/`iptables` (Linux) ở tầng mạng; `--drop` của chương trình chỉ dùng để thử nhanh cơ chế che lỗi/jitter, không thay thế số liệu mạng thật.
- Tỉ lệ mất ước lượng từ số thứ tự: `(số gói gửi − số gói nhận hợp lệ) / số gói gửi` hoặc từ bộ đếm `mat`/`phat`.
- Khi dùng Relay, chính sách mạng tại máy chủ và đường truyền từng máy khách tới Relay ảnh hưởng số liệu; cần ghi rõ topology và thời điểm đo.
