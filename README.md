# BT04 – Phát âm thanh trực tiếp (radio nội bộ) – Nhóm 03

Bài tập nhóm Bài 08 – Lập trình UDP Multicast. Đề của nhóm 03: **BT04 – Phát âm thanh trực tiếp (radio nội bộ)**.

Ứng dụng Java SE 11, chỉ dùng thư viện chuẩn (JDK): `MulticastSocket`, `DatagramSocket`, `DatagramPacket`, `TargetDataLine`, `SourceDataLine`. Không cần VPN, phần mềm mạng ảo hay mở cổng trên máy Sender/Receiver.

## 1. Các chế độ mạng

| Chế độ | Lệnh | Khi nào dùng |
|---|---|---|
| **Multicast LAN** (mặc định) | `send ...` / `recv ...` | Các máy cùng một LAN, không qua router; đúng mô hình multicast của bài. Kênh 1 `239.255.3.1:5030`, kênh 2 `239.255.3.2:5030`, TTL 1. |
| **Relay công khai** (khuyên dùng cho demo 3 mạng) | `relay` + `send/recv --relay <IP-công-khai>:<cổng> --room <tên-phòng>` | 3 máy ở 3 mạng khác nhau (Wi-Fi trường, Wi-Fi nhà, hotspot điện thoại...). Mỗi máy chỉ cần **outbound UDP ra Internet**; Relay là một máy chủ có địa chỉ IP công khai. |
| **Unicast trực tiếp** (tùy chọn) | `send ... --unicast <ip:port,...>` và `recv --direct --port <n>` | Máy gửi gọi trực tiếp tới từng IP:port máy nhận (cùng LAN, hoặc **Tailscale `100.x.y.z`**). Chỉ 1 kênh; không có máy chủ trung gian. |
| **Tailscale** (test từ xa không cần VPS) | `relay` trên 1 máy Tailscale + `--relay <IP-Tailscale>:5030` (hoặc `--unicast`/`--direct`) | Tailscale không truyền multicast (`239.255.3.1`), nên dùng unicast qua IP `100.x.y.z` của Tailscale. |

### Vì sao cần Relay khi 3 máy khác mạng?

- Multicast TTL 1 chỉ đi trong một LAN; router/NAT giữa 3 mạng không chuyển tiếp multicast.
- Hai máy nhận sau NAT/hotspot không có địa chỉ công khai cố định để Sender gửi thẳng tới.
- **Relay** là một tiến trình Java chạy trên máy chủ có IP công khai, lắng nghe một cổng UDP (mặc định `5030`). Sender và 2 Receiver chủ động gửi gói đăng ký ra Relay; Relay học địa chỉ nguồn (IP:cổng sau NAT) của từng máy rồi chuyển tiếp từng gói âm thanh của Sender tới cả 2 Receiver cùng `room` + `channel`.

```
   R1 – Sender (mạng trường)          R3 – Receiver (Wi-Fi nhà)
   IP LAN 10.x.x.x                    IP LAN 192.168.x.x
          \                               /
           \  UDP ra ngoài              /
            v                           v
         +-----------------------------------------+
         | RelayServer – VPS/IP công khai :5030    |
         | (UDP vào 5030; không cần VPN)           |
         +-----------------------------------------+
            ^                           ^
           /                             \
   R4 – Receiver (hotspot)          R1 cũng gửi gói âm thanh lên Relay
   IP LAN 172.20.x.x                Relay nhân bản tới R3 và R4
```

Mỗi máy khách mở một cổng UDP nội bộ (do hệ điều hành chọn) và gửi REGISTER/âm thanh từ chính cổng đó ra Relay, nên NAT/router nhà tự mở ánh xạ trạng thái cho luồng ra và gói trả về tới đúng máy. Không cần port forwarding hay VPN trên 3 máy demo. Chỉ **máy chủ Relay** cần IP công khai và mở UDP `5030` cả ở firewall hệ điều hành lẫn firewall/security group của nhà cung cấp VPS.

## 2. Tham số riêng của nhóm 03

| Tham số | Giá trị |
|---|---|
| Địa chỉ nhóm multicast | `239.255.3.1` |
| Cổng multicast | `5030` (`5000 + 10 × 3`) |
| Cổng Relay | `5030` UDP trên máy chủ công khai |
| Cổng phản hồi unicast | `5031` (BT04 không dùng) |
| Định danh đầu mọi gói | `M031` (4 byte ASCII) |
| TTL mặc định | `1` |
| Tỉ lệ mất gói giả lập khi kiểm thử | `5%` |
| Khung âm thanh mặc định | `20 ms` |

Hằng số trong `src/main/java/io/github/galaxyvn/bt04/Protocol.java`; cấu hình mặc định cho NetBeans trong `Config.java`.

## 3. Yêu cầu và biên dịch

- JDK 11 trở lên (`java`, `javac` trong `PATH`). Không bắt buộc Maven/NetBeans.
- Chạy các lệnh dưới đây **trong thư mục `SourceCode`**.

Không dùng Maven:

```
javac -encoding UTF-8 --release 11 -d out src/main/java/io/github/galaxyvn/bt04/*.java
java -cp out io.github.galaxyvn.bt04.RadioApp list
```

Tạo JAR chạy được (tiện copy sang máy chủ Relay):

```
jar --create --file bt04-radio.jar --main-class io.github.galaxyvn.bt04.RadioApp -C out .
java -jar bt04-radio.jar list
```

Có Maven: `mvn package`, rồi thay `java -cp out io.github.galaxyvn.bt04.RadioApp` bằng `java -jar target/bt04-multicast-radio-1.0.0.jar` (hoặc dùng `out`).

## 4. Triển khai Relay trên máy chủ công khai

Cần một máy chủ Linux/Windows có **IPv4 công khai** (VPS, máy chủ lớp, hoặc máy trong mạng có port forwarding UDP 5030). Ví dụ VPS Ubuntu:

1. Mở UDP 5030 tại **security group / firewall của nhà cung cấp** (inbound UDP từ `0.0.0.0/0` tới cổng 5030; có thể giới hạn theo IP trường nếu muốn).
2. Mở firewall trong máy chủ:
   ```
   sudo ufw allow 5030/udp
   ```
   Windows Server (PowerShell Administrator):
   ```
   New-NetFirewallRule -DisplayName "BT04 Relay UDP 5030" -Direction Inbound -Protocol UDP -LocalPort 5030 -Action Allow
   ```
3. Copy `SourceCode` hoặc `bt04-radio.jar` lên máy chủ (JDK 11+). Chạy:
   ```
   java -jar bt04-radio.jar relay --port 5030
   ```
   Log sẽ báo `UDP relay dang lang nghe 0.0.0.0:5030` và liệt kê IP nội bộ; muốn chạy nền: `nohup java -jar bt04-radio.jar relay --port 5030 > relay.out 2>&1 &`; có thể thêm `--csv logs/relay-public.csv`.
4. Kiểm tra từ máy khách xem cổng UDP có tới được Relay không (lệnh `nc -u` có thể không đủ tin cậy vì UDP không kết nối; hãy chạy Receiver ở bước 5 và xem log Relay có đếm `register_receiver`/`active_receivers`).
5. Relay dùng giao thức riêng; mọi gói không bắt đầu `M031`/sai định dạng bị bỏ. Đây là lớp chuyển tiếp cho bài thực hành: **không có mã hóa/xác thực mạnh**. Khi demo nên đặt `--room` khó đoán (tối đa 32 ký tự `a-z A-Z 0-9 _ . -`), không dùng Relay cho dữ liệu nhạy cảm, và tắt Relay sau khi demo (`Ctrl+C`).

## 5. Demo 3 máy ở 3 mạng khác nhau

Giả sử Relay có IP công khai `<RELAY_IP>` (ví dụ `203.0.113.10`), dùng phòng `bai08-nhom03`, cổng `5030`.

### Chuẩn bị chung (trên cả 3 máy)

- Máy có JDK 11+; copy `SourceCode` (hoặc `bt04-radio.jar`). Chạy lệnh trong thư mục `SourceCode`.
- Ba máy dùng ba mạng khác nhau và đều **ra Internet được**. Ghi lại `ipconfig`/`ip addr`, gateway và tên card mạng để chứng minh 3 mạng khác nhau.
- Không cần cài VPN, không cần sửa firewall trên 3 máy khách (kết nối UDP do máy khách khởi tạo ra ngoài; nếu mạng trường/nhà chặn UDP ra ngoài hoàn toàn thì đổi mạng hotspot hoặc dùng cổng UDP 443 nếu chính sách cho phép – Relay nhận `--port` tùy chọn).
- Không cần biết IP LAN của nhau; tất cả chỉ cần `<RELAY_IP>`.

### Bước 1 – Bật Relay (trên VPS/máy chủ)

```
java -jar bt04-radio.jar relay --port 5030 --csv logs/relay-public.csv
```

### Bước 2 – Hai máy nhận (R3 ở mạng nhà, R4 ở hotspot)

Mở mỗi máy một cửa sổ, chạy cùng phòng và cùng kênh:

```
java -cp out io.github.galaxyvn.bt04.RadioApp recv --relay <RELAY_IP>:5030 --room bai08-nhom03 --channel 1 --jitter 200 --log logs/r3-public.log --csv logs/r3-public.csv --duration 90
```

Trên máy còn lại thay `r3` bằng `r4` (có thể đổi cổng nội bộ bằng `--local-port 6000` nếu cần; mặc định `0` = hệ điều hành tự chọn). Log phải có `Relay ACK: room=bai08-nhom03 ... soMayNhan=...`; nếu chưa có ACK sau 5 s, kiểm tra UDP 5030 ở firewall/security group của Relay hoặc mạng đang chặn UDP.

### Bước 3 – Máy gửi (R1 ở mạng trường)

```
java -cp out io.github.galaxyvn.bt04.RadioApp send sample.wav --relay <RELAY_IP>:5030 --room bai08-nhom03 --loop --duration 60 --csv logs/r1-public.csv
```

- Một input → kênh 1. Muốn phát 2 kênh: `send kenh1.wav kenh2.wav --relay ... --room ... --loop` (máy nhận chọn `--channel 1` hoặc `--channel 2`, có thể gõ `2` + Enter khi đang chạy để chuyển kênh).
- Sender và Receiver cùng phòng/channel mới nhận nhau. Sender in `ACK dang ky ... soMayNhan=2` khi cả 2 máy nhận đã đăng ký; Relay in `forwarded_packets`, `forwarded_copies`, `active_receivers`.
- Nếu máy gửi dùng chính máy chủ Relay (cùng máy) thì thay `<RELAY_IP>` bằng `127.0.0.1`.

### Bước 4 – Quan sát và chụp minh chứng

- Trên R3/R4: `[Dinh dang]` xuất hiện, dòng `nhan`/`phat` tăng, nghe âm thanh; log `Relay ACK ... soMayNhan=...` và CSV.
- Trên R1: `[Relay] ACK dang ky gui: ... so may nhan=2`, `[Gui] ... daGui=...`.
- Trên VPS: log Relay mỗi giây có `active_receivers=2`, `forwarded_copies` ≈ 2 × `forwarded_packets`; CSV `logs/relay-public.csv`.
- Wireshark (nếu cần): trên R1 lọc `udp.port == 5030` thấy gói `M031` đi tới `<RELAY_IP>`; trên R3/R4 thấy UDP tới từ `<RELAY_IP>:5030` (cổng nguồn 5030, đích là cổng nội bộ máy nhận), payload `M031`. Trên Relay thấy gói vào từ 3 IP công khai của 3 mạng.
- Ghi lại IP/gateway/tên mạng 3 máy để chứng minh khác mạng. Ba máy không cần cùng LAN hay cùng Wi-Fi.

### Lưu ý khi demo thực tế

- Relay phải đang chạy và UDP 5030 phải đi tới được theo cả hai chiều tới máy khách (NAT của mạng khách cho phép gói trả về của luồng UDP mà máy khách đã mở). Một số mạng công cộng chặn UDP ra ngoài: thử hotspot điện thoại hoặc đổi `--port` Relay/cả hai phía (ví dụ 443 UDP nếu mạng cho phép) – bản thân ứng dụng không phụ thuộc số cổng.
- `--room` phải giống nhau trên Sender/Receiver; mặc định `bt04-nhom03`. Kênh 1 và 2 tách riêng trong cùng phòng.
- Chất lượng phụ thuộc RTT/đường truyền từng máy tới Relay. Mạng 4G/Wi-Fi dao động có thể cần tăng `--jitter 300..500`; đây là độ trễ đánh đổi để hạn chế underrun.
- Với 2 máy nhận, Relay gửi 2 bản copy cho mỗi gói âm thanh (bản gốc Sender→Relay + 2 bản Relay→Receiver). Đây là relay tầng ứng dụng, không phải multicast router.

## 6. Chạy cùng LAN bằng multicast (mô hình gốc)

```
java -cp out io.github.galaxyvn.bt04.RadioApp list
java -cp out io.github.galaxyvn.bt04.RadioApp recv --iface <card-mạng> --channel 1 --jitter 200 --duration 30 --log logs/recv-lan.log --csv logs/recv-lan.csv
java -cp out io.github.galaxyvn.bt04.RadioApp send sample.wav --iface <card-mạng> --loop --duration 15 --csv logs/send-lan.csv
```

- `list` in ra các card có IPv4; truyền `--iface` cho Sender/Receiver. Mặc định tự chọn card multicast có IPv4 không link-local đầu tiên.
- Mở UDP 5030 trên firewall máy nhận (Windows `netsh advfirewall firewall add rule name="BAI08-M03" dir=in action=allow protocol=UDP localport=5030 profile=any`), hoặc bấm Allow khi Windows hỏi. Linux: `sudo ufw allow 5030/udp`. macOS: cho phép Java/NetBeans nhận kết nối và bật Local Network.
- Không dùng `--relay`/`--unicast`/`--direct` thì mặc định là multicast LAN. TTL mặc định 1.

### Tùy chọn Sender

```
send <input1> [<input2>] [--iface <card>] [--group 239.255.3.1] [--port 5030] [--ttl 1]
     [--frame-ms 20] [--speed 1.0] [--loop] [--drop 0..100] [--duration <giây>] [--csv <file>]
     [--relay <host:port> [--room <phòng>]]
     [--unicast <ip:port[,ip:port...]>]
```

- Input: đường dẫn WAV PCM hoặc `mic` (micro 16 kHz/16-bit/mono, 20 ms = 640 byte/khung). 1 input → kênh 1; 2 input → kênh 1 và kênh 2 (mỗi kênh một luồng).
- `--relay <IP-công-khai>:<cổng>`: gửi qua RelayServer tới các Receiver trong cùng phòng. Không cần `--iface`.
- `--unicast ip:port[,ip:port...]`: gửi trực tiếp 1 bản tới từng đích; chỉ dùng cho 1 input (1 kênh), không thể kết hợp `--relay`. Dùng khi 2 máy định tuyến trực tiếp được tới nhau.
- `--loop` lặp lại WAV; `--speed 2.0`/`0.5` thay đổi nhịp gửi; `--drop` bỏ gói ngẫu nhiên để thử che lỗi; `--csv` ghi `seq,send_ms`.
- `--relay` và `--unicast` loại trừ nhau; `--room` chỉ hợp lệ với `--relay` (1–32 ký tự `a-z A-Z 0-9 _ . -`).

### Tùy chọn Receiver

```
recv [--iface <card>] [--group 239.255.3.1] [--port 5030] [--channel 1|2] [--jitter 100..500]
     [--conceal on|off] [--drop 0..100] [--duration <giây>] [--log <file>] [--csv <file>]
     [--switch <kênh>@<giây>]
     [--relay <host:port> --room <phòng> [--local-port 0]]
     [--direct --port <n>]
```

- `--relay <IP>:<cổng>`: nhận qua RelayServer. Máy nhận tự đăng ký địa chỉ nguồn với Relay, mở cổng UDP nội bộ (mặc định 0 = tự chọn). Không cần `--iface`/`--group`.
- `--direct --port <n>`: nhận unicast trực tiếp tại cổng cố định `<n>` (không join multicast). Mỗi tiến trình Receiver trên cùng máy cần cổng riêng nếu nhận direct; `--local-port` chỉ dùng cho relay.
- `--channel`: chuyển kênh khi đang chạy bằng cách gõ `1`/`2` + Enter, hoặc `--switch 2@5` tự chuyển sau 5 s.
- `--jitter 100..500` ms: kích thước bộ đệm jitter; `--conceal on` lặp khung trước khi mất gói, `off` chèn im lặng; `--drop` giả lập mất gói phía nhận; `--log`/`--csv` ghi sự kiện/lịch sử khung.
- Máy không có thiết bị âm thanh: Receiver tự chuyển sang chế độ không phát loa nhưng vẫn đếm/đệm theo thời gian.

### Tùy chọn Relay

```
relay [--port 5030] [--duration <giây>] [--csv <file>]
```

Relay lắng nghe UDP mọi IPv4 trên `<port>`, định tuyến theo `(room, channel)` và vai trò. Chạy `relay` không tham số là vô hạn (Ctrl+C in tổng kết). `--csv` ghi mỗi giây: `time_ms,active_senders,active_receivers,register_sender,register_receiver,audio_in,forwarded_packets,forwarded_copies,forwarded_bytes,no_receiver,unknown_sender,invalid`.

## 7. Chạy thử nhanh trên một máy (loopback) – kiểm chứng mã nguồn

Trong một máy Windows có thể mở 4 cửa sổ PowerShell tại `SourceCode`. Thứ tự dưới đây tạo thêm tình huống **Receiver thứ hai vào muộn**: R1 đăng ký trước khi Sender phát, R2 đăng ký khoảng 1,5 giây sau khi Sender bắt đầu.

```
# 1) Relay (chạy trước)
java -cp out io.github.galaxyvn.bt04.RadioApp relay --port 5030 --duration 15 --csv logs/TC15-relay-local.csv > logs/TC15-relay-local.out 2>&1

# 2) Receiver R1 (chạy sau Relay khoảng 0,6 giây)
java -cp out io.github.galaxyvn.bt04.RadioApp recv --relay 127.0.0.1:5030 --room demo03 --channel 1 --jitter 200 --duration 14 --log logs/TC15-relay-local-r1.log --csv logs/TC15-relay-local-r1.csv

# 3) Sender (chạy sau R1 khoảng 0,6 giây)
java -cp out io.github.galaxyvn.bt04.RadioApp send sample.wav --relay 127.0.0.1:5030 --room demo03 --loop --duration 10 --csv logs/TC15-relay-local-send.csv

# 4) Receiver R2 (chạy sau Sender khoảng 1,5 giây)
java -cp out io.github.galaxyvn.bt04.RadioApp recv --relay 127.0.0.1:5030 --room demo03 --channel 1 --jitter 200 --duration 10 --log logs/TC15-relay-local-r2.log --csv logs/TC15-relay-local-r2.csv
```

Kết quả đã chạy trên mã nguồn cuối (xem `DEVLOG.md` mục TC15, `logs/TC15-relay-local*`):

- **Sender:** `daGui=501`, `bo=0`, `tongByte=160320`, thời gian 10003 ms; log nhận ACK báo `so may nhan=1` rồi `so may nhan=2` khi R2 vào muộn.
- **Relay:** `dangKyGui=5`, `dangKyNhan=12` (đăng ký được làm mới trong suốt phiên), `audioVao=511` (501 DATA + 10 FORMAT), `goiChuyenTiep=511`, `banSao=942`, `byte=311658`, `khongCoNguoiNhan=0`, `goiSai=0`, `nguoiGuiHienTai=1`, `nguoiNhanHienTai=2`.
- **R1:** `nhan=501`, `phat=470`, `mat=0`, `saiThuTu=0`, `muon=0`, `trung=0`, `saiDinhDanh=0`, `saiDoDai=0`, `dropGiaLap=0`, `che=0`, `tongByte=160320`; tổng kết ngay khi kết thúc chưa phát hết hàng đợi jitter (`rong=163`, `boQuaKhoiDong=31`).
- **R2 (vào muộn):** `nhan=399`, `phat=362`, `mat=0`, các bộ đếm lỗi/trùng/muộn `=0`, `chuaCoDinhDang=24` (các khung DATA tới trước khi R2 nhận được FORMAT đầu tiên), `rong=67`, `boQuaKhoiDong=37`, `tongByte=127680`. Số khung nhận ít hơn R1 vì R2 vào muộn và thời lượng chạy ngắn hơn, không phải mất gói.

Thời gian chạy trên máy này bao gồm độ trễ khởi động tiến trình; không phải phép đo chất lượng mạng thật.

Kiểm tra unicast trực tiếp trên một máy (TC16, chạy lại trên mã nguồn cuối): 2 Receiver `recv --direct --port 5030 --jitter 200 --duration 9 ...` và `recv --direct --port 5031 --jitter 200 --duration 9 ...`, sau đó Sender `send sample.wav --unicast 127.0.0.1:5030,127.0.0.1:5031 --loop --duration 6`. Kết quả `logs/TC16-direct-unicast*`: Sender `daGui=301`, `bo=0`, `tongByte=96320`; cả hai Receiver `nhan=301`, `phat=260`, `mat=0`, `saiThuTu=0`, `muon=0`, `trung=0`, `saiDinhDanh=0`, `saiDoDai=0`, `dropGiaLap=0`, `tongByte=96320`.

Kiểm tra Relay hai kênh và chuyển kênh động (TC17, `logs/TC17-relay-switch*`): Sender phát `sample.wav` kênh 1 (8000 Hz, 320 byte/khung) và `chan2.wav` kênh 2 (11025 Hz, 440 byte/khung), mỗi kênh `daGui=401`, `bo=0`. R1 bắt đầu kênh 1 rồi `--switch 2@5`; R2 ở kênh 2. Sau khi R1 chuyển sang kênh 2, Sender kênh 1 nhận ACK `1 → 0` máy nhận, kênh 2 nhận `1 → 2`; R1 nhận FORMAT 8000 Hz rồi FORMAT 11025 Hz và kết thúc `nhan=352`, `mat=0`; R2 kết thúc `nhan=401`, `mat=0`. Relay: `dangKyGui=8`, `dangKyNhan=11`, `audioVao=818`, `goiChuyenTiep=622`, `banSao=818`, `khongCoNguoiNhan=196` (khoảng thời gian kênh 1 không còn máy nhận), `goiSai=0`, `nguoiGuiHienTai=2`.

Lưu ý: các log loopback chứng minh luồng gói/định dạng/relay hoạt động, **không** thay thế minh chứng chạy trên 3 máy vật lý ở 3 mạng. Các nội dung này được ghi rõ trong `DEVLOG.md` và báo cáo.

## 8. Cấu hình chạy bằng NetBeans (`Config.java`)

NetBeans chạy lớp chính không kèm tham số; khi đó `RadioApp` đọc `Config.java`. Sửa trực tiếp các hằng rồi bấm Run:

```java
static final String MODE = "list";       // "list" | "send" | "recv" | "relay"
static final String IFACE = "";          // card mạng multicast (lấy từ MODE="list"), "" = tự chọn
static final String RELAY = "";          // ví dụ "203.0.113.10:5030" khi dùng relay; "" nếu không
static final String ROOM = Protocol.DEFAULT_ROOM;
static final int PORT = 5030;
static final String[] SEND_INPUTS = {"sample.wav"}; // WAV hoặc "mic"; 2 phần tử = 2 kênh
static final String UNICAST_TARGETS = ""; // "ip:port,..." khi không dùng relay
static final int CHANNEL = 1;
static final int SWITCH_TO_CHANNEL = 0;   // >0: tự chuyển sau SWITCH_AFTER_SEC giây
static final int JITTER_MS = 200;         // 100..500
static final boolean CONCEAL = true;
static final boolean DIRECT_RECV = false;
static final long DURATION_SEC = 0;       // 0 = vô hạn/Ctrl+C
```

Có tham số dòng lệnh thì `Config` bị bỏ qua. Có `RELAY` thì Sender/Receiver tự dùng `--relay` + `--room`; `DIRECT_RECV` chỉ dùng khi không có `RELAY`.

## 9. Cấu trúc thư mục và tài liệu

```
SourceCode/
├── pom.xml
├── README.md       hướng dẫn chạy, triển khai relay, demo 3 mạng
├── PROTOCOL.md     định dạng gói, giao thức relay, thuật toán
├── DEVLOG.md       nhật ký phát triển + kết quả kiểm thử
├── logs/           log/CSV các lần chạy loopback trên 1 máy
└── src/main/java/io/github/galaxyvn/bt04/
    ├── RadioApp.java      điểm vào (list | send | recv | relay)
    ├── Config.java        cấu hình mặc định cho NetBeans
    ├── Cli.java           đọc tham số dòng lệnh
    ├── Protocol.java      hằng số nhóm 03, đóng/cắt gói FORMAT/DATA/REGISTER/ACK
    ├── Sender.java        đọc WAV/mic, phát theo nhịp (multicast/unicast/relay)
    ├── Receiver.java      nhận, jitter buffer, phát loa, che lỗi, chuyển kênh, relay
    └── RelayServer.java   máy chủ chuyển tiếp UDP cho các máy khác mạng
```

Chi tiết định dạng gói và thuật toán: [PROTOCOL.md](PROTOCOL.md). Lịch sử và kết quả kiểm thử: [DEVLOG.md](DEVLOG.md).

## 10. Ghi chú kỹ thuật

- Các `.log/.csv/.out` trong `logs/` là kết quả chạy loopback trên **một máy**; không dùng làm minh chứng cho 3 máy thật.
- `RadioApp` đặt `java.net.preferIPv4Stack=true` trước khi dùng mạng để tránh `Invalid argument: setsockopt` khi JDK chạy dual-stack trên Windows. Ứng dụng chỉ dùng IPv4.
- Khi Relay chuyển tiếp, IP nguồn của gói tới Receiver là IP của Relay, cổng nguồn là cổng Relay; Receiver chỉ chấp nhận ACK từ Relay đã cấu hình. Relay chỉ chuyển FORMAT/DATA từ Sender đã đăng ký tới Receiver đã đăng ký trong cùng phòng/kênh.
- Relay là thành phần do nhóm tự viết trong bài; không phụ thuộc dịch vụ bên ngoài, không dùng VPN. Vì là đồ án học tập, giao thức không mã hóa; không dùng cho dữ liệu thật/nhạy cảm trên Internet công cộng.
