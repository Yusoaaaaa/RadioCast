# BT04 – Phát âm thanh trực tiếp (radio nội bộ) – Nhóm 03

Bài tập nhóm Bài 08 – Lập trình UDP Multicast. Đề của nhóm 03: **BT04 – Phát âm thanh trực tiếp (radio nội bộ)**.

Ứng dụng Java SE 11 dùng `MulticastSocket`/`DatagramPacket` (không dùng thư viện multicast/streaming có sẵn):

- **Sender**: đọc tệp WAV PCM (hoặc thu trực tiếp từ micro qua `TargetDataLine`), chia thành khung (mặc định 20 ms), gửi vào nhóm multicast đúng nhịp bitrate; gửi kèm gói mô tả định dạng định kỳ mỗi 1 giây. Hỗ trợ **2 kênh** (`239.255.3.1` và `239.255.3.2`) cho yêu cầu nâng cao.
- **Receiver**: nghe nhóm multicast, tự cấu hình theo gói định dạng, đệm jitter theo số thứ tự, bỏ gói đến muộn, phát ra loa bằng `SourceDataLine`; **chuyển kênh 1/2 khi đang chạy** (gõ số kênh + Enter); che lỗi mất gói bằng cách lặp khung trước/im lặng; hiển thị số gói nhận, mất, sai thứ tự, đến muộn, mức bộ đệm.

## Tham số riêng của nhóm 03

| Tham số | Giá trị |
|---|---|
| Địa chỉ nhóm multicast | `239.255.3.1` |
| Cổng multicast | `5030` |
| Cổng phản hồi unicast (nếu có) | `5031` (BT04 không dùng) |
| Định danh đầu mọi gói | `M031` (4 byte ASCII) |
| TTL mặc định | `1` |
| Tỉ lệ mất gói giả lập khi kiểm thử | `5%` = 5% × ((3 mod 3) + 1) |
| Khung âm thanh mặc định | `20 ms` |

Các hằng số nằm trong `src/main/java/io/github/galaxyvn/bt04/Protocol.java`.

## Yêu cầu

- JDK 11 trở lên.
- (Tùy chọn) Maven hoặc NetBeans để mở project; không bắt buộc.
- 3 máy trong cùng mạng LAN cho demo thật. Chạy nhiều cửa sổ trên một máy chỉ để kiểm thử.

## Chạy bằng NetBeans (không cần nhập tham số)

NetBeans chạy lớp chính với danh sách tham số rỗng. Khi đó `RadioApp` đọc cấu hình mặc định trong:

`src/main/java/io/github/galaxyvn/bt04/Config.java`

Mở file này, sửa các hằng số rồi bấm Run:

```java
static final String MODE = "recv";      // "list" | "send" | "recv"
static final String IFACE = "";         // ten card mang (lay tu MODE = "list"), "" = tu chon
static final int CHANNEL = 1;           // receiver: kenh 1/2
static final int SWITCH_TO_CHANNEL = 0; // > 0: tu chuyen kenh sau SWITCH_AFTER_SEC giay
static final int JITTER_MS = 200;       // 100..500
static final boolean CONCEAL = true;    // true = lap khung truoc, false = im lang
static final String[] SEND_INPUTS = {"sample.wav"}; // 1-2 input, moi input la file WAV hoac "mic"
static final boolean LOOP = true;
static final double SPEED = 1.0;
static final long DURATION_SEC = 0;     // 0 = chay den khi bam Stop
static final double DROP_PERCENT = 0.0; // gia lap mat goi (%)
static final String SEND_CSV_FILE = "logs/send.csv";
static final String LOG_FILE = "logs/recv.log";
static final String RECV_CSV_FILE = "logs/recv.csv";
```

Cách dùng trong NetBeans:

1. Đặt `MODE = "list"`, Run để xem tên card mạng (ví dụ `wireless_32768`), điền vào `IFACE`.
2. Máy gửi: đặt `MODE = "send"`, sửa `SEND_INPUTS` (đường dẫn WAV hoặc `"mic"`; đường dẫn tương đối tính từ thư mục project `SourceCode`), bấm Run.
3. Máy nhận: đặt `MODE = "recv"`, chọn `CHANNEL`/`JITTER_MS`/`CONCEAL`, bấm Run. Muốn tự chuyển kênh khi demo mà không gõ bàn phím: đặt `SWITCH_TO_CHANNEL = 2`, `SWITCH_AFTER_SEC = 5` (hoặc gõ `2` + Enter trong cửa sổ Output nếu console cho nhập).
4. Chạy bằng dòng lệnh có tham số thì `Config.java` bị bỏ qua, tham số CLI được dùng như bình thường.

## Biên dịch và chạy

Không cần Maven, chạy trong thư mục `SourceCode`:

```
javac -encoding UTF-8 --release 11 -d out src/main/java/io/github/galaxyvn/bt04/*.java
java -cp out io.github.galaxyvn.bt04.RadioApp list
```

Có Maven (hoặc mở thư mục này bằng NetBeans):

```
mvn package
java -cp target/classes io.github.galaxyvn.bt04.RadioApp list
```

### 1. Liệt kê card mạng

```
java -cp out io.github.galaxyvn.bt04.RadioApp list
```

Chọn card đang dùng chung LAN (Wi-Fi/Ethernet có IP IPv4). Truyền `--iface <tên>` cho cả Sender và Receiver. Nếu bỏ trống, chương trình tự chọn card multicast đầu tiên có IPv4 (ưu tiên IP không phải link-local).

### 2. Sender

```
java -cp out io.github.galaxyvn.bt04.RadioApp send <input1> [<input2>] [--iface <card>] [--loop] \
    [--group 239.255.3.1] [--port 5030] [--ttl 1] [--frame-ms 20] \
    [--speed 1.0] [--drop 0] [--duration <giây>] [--csv logs/send.csv]
```

| Tùy chọn | Ý nghĩa |
|---|---|
| `<input1> [<input2>]` | Mỗi input là đường dẫn tệp WAV PCM **hoặc** từ khóa `mic` (thu trực tiếp từ micro `TargetDataLine`, 16 kHz/16-bit/mono). 1 input → kênh 1 (`239.255.3.1`); 2 input → kênh 1 (`239.255.3.1`) và kênh 2 (`239.255.3.2`), cùng cổng 5030 |
| `--loop` | Phát lặp lại tệp WAV từ đầu (tiện cho máy vào giữa chừng; micro không lặp) |
| `--speed <x>` | Tốc độ so với bitrate gốc: `1.0` bình thường, `2.0` gấp đôi, `0.5` chậm một nửa |
| `--ttl <n>` | TTL multicast (mặc định 1; thử `0` để quan sát) |
| `--drop <phần trăm>` | Giả lập bỏ gói ngẫu nhiên phía gửi (chỉ để thử che lỗi; không thay thế clumsy khi đo) |
| `--duration <giây>` | Tự dừng sau số giây (0 = chạy đến hết tệp hoặc Ctrl+C) |
| `--csv <file>` | Ghi `seq,send_ms` từng khung đã gửi (2 kênh: tự thêm `-ch1`, `-ch2` vào tên tệp) |

Ví dụ phát 2 kênh (kênh 1 từ WAV, kênh 2 từ micro):

```
java -cp out io.github.galaxyvn.bt04.RadioApp send nhac.wav mic --iface <card> --loop
```

Muốn đổi địa chỉ nhóm: `--group 239.255.3.1` là octet cuối `.1`; với 2 kênh, chương trình giữ 3 octet đầu và đổi octet cuối thành `1` và `2`.

### 2b. Gửi unicast tới máy nhận ở mạng khác (ví dụ qua Tailscale)

Mặc định Sender gửi multicast trong LAN. Nếu cần máy nhận ở mạng khác (ví dụ điện thoại phát hotspot, 2 laptop nhận vào hotspot) thì dùng tùy chọn `--unicast` để gửi trực tiếp UDP unicast tới từng máy nhận qua Tailscale (như Bai07):

```
java -cp out io.github.galaxyvn.bt04.RadioApp send nhac.wav --iface wireless_32768 \
    --unicast 100.x.y.z:5030,100.a.b.c:5030 --loop
```

Hoặc trong `Config.java`:
```java
static final String UNICAST_TARGETS = "100.x.y.z:5030,100.a.b.c:5030";
```

Chuẩn bị:
1. Cài Tailscale và đăng nhập cùng tailnet (hoặc chia sẻ thiết bị như Bai07) trên máy MSI và 2 laptop nhận; chạy `tailscale ip -4` trên mỗi máy nhận để lấy IP `100.x.x.x`.
2. 2 laptop nhận kết nối hotspot/Wi-Fi của mình, chạy Receiver bình thường (`--iface <tên card Wi-Fi>`); socket lắng nghe UDP cổng 5030 nhận được cả unicast (không cần join nhóm multicast). Mở firewall UDP 5030 trên máy nhận (Windows rule `profile=any`; macOS cho phép Java và bật Local Network).
3. Chạy Sender với `--unicast <IP-Tailscale-máy-nhận-1>:5030,<IP-Tailscale-máy-nhận-2>:5030`. Khi có `--unicast`, Sender gửi unicast thay vì multicast (không gửi kèm multicast); chỉ dùng cho 1 kênh âm thanh.
4. Kiểm chứng: Receiver hiện `[Dinh dang]` và `nhan` tăng; Wireshark trên MSI/Receiver thấy UDP cổng 5030 tới địa chỉ `100.x` (trên đường đi được Tailscale mã hóa WireGuard).

Lưu ý: theo yêu cầu chính thức BT04, demo nên dùng multicast trong cùng LAN; `--unicast` chỉ là tùy chọn phụ khi muốn demo 2 máy nhận ở mạng khác mà không cần relay.

### 3. Receiver

```
java -cp out io.github.galaxyvn.bt04.RadioApp recv [--iface <card>] [--channel 1|2] \
    [--group 239.255.3.1] [--port 5030] [--jitter 200] [--conceal on|off] \
    [--drop 0] [--duration <giây>] [--log logs/recv.log] [--csv logs/recv.csv]
```

| Tùy chọn | Ý nghĩa |
|---|---|
| `--channel <k>` | Vào kênh `k` lúc khởi động: `239.255.3.<k>` (k = 1 hoặc 2). **Khi đang chạy, gõ `1` hoặc `2` rồi Enter để chuyển kênh** (leave nhóm cũ, join nhóm mới, tự cấu hình lại theo FORMAT) |
| `--jitter <ms>` | Kích thước bộ đệm jitter, 100–500 ms (mặc định 200) |
| `--conceal on\|off` | `on`: lặp khung trước khi mất gói; `off`: chèn im lặng (mặc định `on`) |
| `--drop <phần trăm>` | Giả lập bỏ gói ngẫu nhiên phía nhận (chỉ để thử che lỗi/jitter) |
| `--duration <giây>` | Tự dừng và in tổng kết (0 = chạy đến Ctrl+C) |
| `--log <file>` | Ghi sự kiện (sai định danh, đổi định dạng, tổng kết) |
| `--csv <file>` | Ghi `seq,send_ms,recv_ms,status` (`recv`/`late`/`dup`/`drop`) |

Máy không có thiết bị âm thanh: Receiver tự chuyển sang chế độ không phát ra loa nhưng vẫn chạy đủ bộ đệm thời gian và các bộ đếm.

### 4. Chạy thử nhanh trên một máy (kiểm thử)

Tạo tệp WAV 8 kHz mono 16-bit bằng Python (hoặc dùng bất kỳ WAV nào):

```python
import wave, math, struct
sr = 8000
w = wave.open("test.wav", "wb"); w.setnchannels(1); w.setsampwidth(2); w.setframerate(sr)
w.writeframes(b"".join(struct.pack("<h", int(12000*math.sin(2*math.pi*440*i/sr))) for i in range(sr*4)))
w.close()
```

Cửa sổ 1 (Receiver):

```
java -cp out io.github.galaxyvn.bt04.RadioApp recv --iface wireless_32768 --jitter 200 --duration 6 --log logs/recv.log
```

Cửa sổ 2 (Sender):

```
java -cp out io.github.galaxyvn.bt04.RadioApp send test.wav --iface wireless_32768 --loop --duration 4
```

## Kiểm thử trên ≥ 3 máy trong LAN

1. Trên mỗi máy: chạy `list` để lấy tên card mạng (ví dụ `wlan0`, `eth0`, `Wi-Fi`, `wireless_32768`); ghi lại hostname + IP (`ipconfig` / `ip addr`).
2. Mở tường lửa Windows cho Java/UDP cổng 5030 (chỉ cần trên máy nhận, nhưng mở trên cả máy gửi để chắc chắn):

```
netsh advfirewall firewall add rule name="BAI08-M03" dir=in action=allow protocol=UDP localport=5030 profile=any
```

Mạng Wi-Fi trường thường được Windows xếp loại **Public** (Inbound = Block). Nếu không gõ được lệnh trên (không có quyền Administrator), lần đầu chạy Receiver hãy bấm **Allow access** khi Windows hỏi firewall và tích cả mạng Public.

Linux: `sudo ufw allow 5030/udp`.

**macOS (MacBook):** firewall của macOS chặn theo ứng dụng, không theo cổng, nên không dùng lệnh `netsh`. Cách làm:

1. Kiểm tra firewall: `/usr/libexec/ApplicationFirewall/socketfilterfw --getglobalstate` (hoặc System Settings → Network → Firewall).
2. Cho phép Java nhận kết nối (chạy trong Terminal, cần quyền admin):
   ```
   JAVA_BIN="$(/usr/libexec/java_home)/bin/java"
   sudo /usr/libexec/ApplicationFirewall/socketfilterfw --add "$JAVA_BIN"
   sudo /usr/libexec/ApplicationFirewall/socketfilterfw --unblockapp "$JAVA_BIN"
   ```
   Nếu chạy trong NetBeans với JDK riêng của NetBeans, thêm đúng đường dẫn `java` mà NetBeans đang dùng (hoặc vào System Settings → Network → Firewall → Options → bấm `+` chọn ứng dụng Java/NetBeans → Allow incoming connections).
3. macOS 15+ (Sequoia): vào **System Settings → Privacy & Security → Local Network**, bật cho Terminal/NetBeans/Java để app được gửi/nhận multicast trong mạng LAN. Khi chạy lần đầu macOS sẽ hỏi “allow … to find and connect to devices on your local network” → bấm **Allow**.
4. Tên card Wi-Fi trên macOS thường là `en0`; vẫn chạy `list` để lấy đúng tên (ví dụ `en0 - Wi-Fi [192.168.x.x]`) rồi điền `IFACE` = `en0` hoặc `--iface en0`. Kiểm tra đã join nhóm: `netstat -g`.

3. Kiểm chứng máy đã tham gia nhóm multicast:
   - Windows: `netsh interface ipv4 show joins`
   - Linux: `ip maddr show`
   - macOS: `netstat -g`
4. Wireshark bộ lọc: `ip.dst == 239.255.3.1 && udp.port == 5030`; xem IGMP bằng `igmp`.
5. Kịch bản bắt buộc của đề (xem thêm bảng trong `DEVLOG.md` và báo cáo):
   - **TC01/TC07**: 3 máy nghe cùng lúc; một máy vào giữa chừng vẫn tự cấu hình đúng định dạng.
   - **TC02/TC03**: bật mất gói 5% bằng clumsy trên máy nhận (Drop, Chance = 5%, Filter `udp.DstPort == 5030`), quan sát bộ đếm mất gói và so sánh `--conceal on` và `--conceal off`.
   - **TC04**: chạy với `--jitter 100`, `200`, `300`, `500` (ít nhất 3 giá trị) để lập bảng độ trễ / số lần mất gói.
   - **TC05/TC06**: Sender `--speed 2.0` (gấp đôi bitrate) và `--speed 0.5` (chậm một nửa), ghi hiện tượng bộ đệm/underrun.
   - **TC08/TC10**: gửi gói sai định danh vào nhóm (bị bỏ và ghi log); gói đến muộn bị bỏ.
   - **TC13** (nâng cao): Sender phát 2 kênh (`send kenh1.wav kenh2.wav --loop`), Receiver chạy `--channel 1`, gõ `2` + Enter để chuyển sang kênh 2 khi đang phát (định dạng kênh 2 khác kênh 1 để thấy tự cấu hình lại).
   - **TC14** (nâng cao): Sender phát trực tiếp từ micro (`send mic`), Receiver vào kênh 1 và nhận đúng định dạng 16000 Hz/16-bit/mono.

Lưu ý mạng Wi-Fi trường có thể chặn multicast giữa các máy. Nếu Wireshark trên máy gửi thấy gói ra nhưng máy nhận không thấy, ghi lại hiện tượng vào báo cáo và thử dùng router/điện thoại phát Wi-Fi riêng (đề cũng gợi ý như vậy).

## Cấu trúc thư mục

```
SourceCode/
├── pom.xml
├── README.md       hướng dẫn chạy
├── PROTOCOL.md     định dạng gói tin, sơ đồ thành phần, thuật toán
├── DEVLOG.md       nhật ký phát triển + kiểm thử
├── logs/           log, CSV kiểm thử mẫu (chạy loopback 1 máy)
└── src/main/java/io/github/galaxyvn/bt04/
    ├── RadioApp.java   điểm vào (list/send/recv)
    ├── Protocol.java   tham số nhóm 03 + đóng/cắt gói + chọn card mạng
    ├── Cli.java        đọc tham số dòng lệnh
    ├── Sender.java     đọc WAV, phát theo nhịp
    └── Receiver.java   nhận, jitter buffer, phát loa, che lỗi, thống kê
```

Chi tiết định dạng gói và thuật toán: [PROTOCOL.md](PROTOCOL.md). Nhật ký làm bài và kết quả kiểm thử: [DEVLOG.md](DEVLOG.md).

## Ghi chú

- Các `.log/.csv/.out` trong `logs/` là kết quả chạy loopback trên **một máy** (kiểm thử chức năng, không dùng làm minh chứng demo nhiều máy).
- Trên Windows với JDK mới, `setNetworkInterface()` có thể ném lỗi `Invalid argument: setsockopt` ở chế độ dual-stack; `RadioApp` đặt `java.net.preferIPv4Stack=true` trước khi dùng mạng để tránh lỗi này (ghi chi tiết trong `DEVLOG.md`).
- BT04 không gửi gói phản hồi unicast nên cổng 5031 chưa sử dụng.
