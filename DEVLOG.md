# DEVLOG.md – Nhật ký phát triển BT04 (Nhóm 03)

> Ngày làm: 2026-12-21. Tất cả kết quả trong thư mục `logs/` là chạy thử **loopback trên 1 máy** (hai tiến trình Sender/Receiver trên cùng máy, card Wi-Fi `10.12.117.246`) để kiểm chứng chức năng. Demo/kết luận cuối cùng cần chạy lại trên ≥ 3 máy vật lý trong LAN theo yêu cầu đề.

## 1. Thiết kế trước khi code

- Chọn đề: nhóm 03 → BT04 (công thức `(03 % 5) + 1 = 4`): **Phát âm thanh trực tiếp (radio nội bộ)**.
- Tham số nhóm: multicast `239.255.3.1:5030` (kênh 2: `239.255.3.2:5030`), định danh `M031`, TTL 1, mất gói 5%, cổng unicast 5031 không dùng.
- Định dạng gói: 2 loại `'F'` (FORMAT, 15 byte) và `'D'` (DATA, 17 + N byte), big-endian; chi tiết ở `PROTOCOL.md`.
- Kiến trúc cơ bản:
  - Sender đọc WAV PCM qua `AudioInputStream`, chuẩn hóa PCM 16-bit LE, chia khung `frameMs` (mặc định 20 ms), gửi DATA theo lịch tuyệt đối `start + seq × frameMs / speed`; gửi FORMAT lặp mỗi 1 s để máy vào sau tự cấu hình.
  - Receiver dùng 2 luồng: `receiver-net` nhận gói và đưa vào `TreeMap` (jitter buffer); luồng chính (`playoutLoop`) phát đúng nhịp 1 khung / `frameMs` ra `SourceDataLine`, có che lỗi lặp khung trước hoặc im lặng.
- Yêu cầu nâng cao (4 điểm):
  - **Micro + 2 kênh**: Sender có input `mic` dùng `TargetDataLine` (16 kHz, 16-bit, mono, khung 20 ms = 640 byte) và hỗ trợ 2 input → 2 nhóm multicast `239.255.3.1` / `239.255.3.2`; Receiver chuyển kênh khi đang chạy (gõ `1`/`2` + Enter → `leaveGroup`/`joinGroup`, cấu hình lại theo FORMAT mới).
  - **Che lỗi mất gói**: `--conceal on` lặp khung trước, `--conceal off` chèn im lặng; so sánh bằng `--drop`/clumsy.

## 2. Lịch sử code chính

1. Tạo project Maven `bt04-multicast-radio`, package `io.github.galaxyvn.bt04`.
2. `Protocol.java`: hằng số nhóm 03, `Format`, đóng/cắt gói FORMAT/DATA, chọn/list `NetworkInterface`, mở `MulticastSocket` cho Sender/Receiver, `addressForChannel` cho kênh 1/2.
3. `Cli.java`: đọc tham số dòng lệnh đơn giản.
4. `Sender.java`: đọc WAV, chuẩn hóa về PCM 16-bit LE (giữ nguyên sampleRate/channels), chia khung, đồng bộ nhịp theo `nanoTime`, gửi FORMAT định kỳ, hỗ trợ `--loop`, `--speed`, `--ttl`, `--drop`, `--csv`; sau đó bổ sung `AudioSource` (WAV/`mic`) và `ChannelSender` chạy song song cho 2 kênh.
5. `Receiver.java`: nhận multicast, kiểm tra `M031` + loại + độ dài, cấu hình lại `SourceDataLine` theo FORMAT, jitter buffer, phát loa, che lỗi, bộ đếm + log + CSV, `--channel` + luồng bàn phím chuyển kênh, tự dừng theo `--duration` hoặc Ctrl+C.
6. `RadioApp.java`: điểm vào `list | send | recv`.
7. `Config.java`: cấu hình mặc định có thể sửa trực tiếp trong code (MODE, IFACE, input, kênh, jitter, che lỗi, tốc độ, log/CSV…) để chạy bằng nút Run của NetBeans mà không cần truyền tham số dòng lệnh. Khi có tham số CLI thì bỏ qua `Config`; thêm `--switch <kênh>@<giây>` để tự chuyển kênh khi demo.

## 3. Thách thức kỹ thuật và cách xử lý

| Hiện tượng | Nguyên nhân | Cách xử lý |
|---|---|---|
| `java.net.SocketException: Invalid argument: setsockopt` khi `out.setNetworkInterface(nif)` trên Windows (JDK 25) | Ở chế độ dual-stack, JDK gọi `setInterface6` với card mạng và bị Windows từ chối trên một số interface (Wi-Fi, adapter ảo) | Đặt `System.setProperty("java.net.preferIPv4Stack", "true")` ở đầu `RadioApp.main` trước khi dùng các lớp mạng (ứng dụng chỉ dùng multicast IPv4). Đã kiểm chứng: hết lỗi, gửi/nhận được. |
| `list` ban đầu hiện nhiều adapter ảo không có IP (Hyper-V filter, WFP, Teredo) | `isUp() && supportsMulticast()` vẫn đúng với adapter ảo | Lọc thêm phải có địa chỉ IPv4; mặc định chọn card có IPv4 không link-local; vẫn có `--iface` để chọn thủ công |
| Mức bộ đệm ban đầu lớn hơn `--jitter` (700 ms với jitter 200 ms) | `openLine()` (mở `SourceDataLine`) chặn luồng nhận ~300 ms ở lần đầu, gói dồn trong socket; sau đó thêm thời gian chờ jitter | Khi đúng `playStartNs`, bỏ bớt khung cũ nhất để bộ đệm chỉ còn đúng `jitterMs / frameMs` khung (`boQuaKhoiDong`), phát gần live edge |
| Máy không có loa / line không hỗ trợ | Môi trường test headless hoặc card âm thanh không hỗ trợ định dạng | `openLine()` bắt exception, ghi log, chạy tiếp chế độ không âm thanh (vẫn tính thời gian và bộ đếm) |
| Chuyển kênh khi `receive()` đang chặn | Gọi `leaveGroup`/`joinGroup` từ luồng khác có thể tranh chấp socket | Luồng bàn phím chỉ đặt cờ `pendingChannel`; luồng `receiver-net` tự xử lý leave/join sau khi `receive()` timeout (300 ms), rồi xoá định dạng/bộ đệm để chờ FORMAT kênh mới |
| TTL = 0 vẫn nhận được gói trên cùng máy | Multicast loopback nội bộ không bị router chặn; TTL chỉ giới hạn số hop khi router chuyển tiếp | Ghi nhận đúng thực tế: trên 1 máy TTL=0 vẫn tới Receiver cục bộ (TC11); cần kiểm tra lại giữa 2 máy/router khi demo để thấy gói không ra khỏi máy gửi/không qua router |
| Gói WAV 44.1 kHz stereo 20 ms có kích thước 3545 byte > MTU 1500 | Một khung 20 ms lớn hơn MTU Ethernet | Vẫn gửi/nhận được trên LAN nhờ phân mảnh IP (TC12: ~1.42 Mbps, không mất gói); nếu cần tránh phân mảnh có thể giảm `--frame-ms` xuống 5–10 ms |
| Không có Maven trên máy kiểm thử | Môi trường chỉ có JDK | Biên dịch trực tiếp bằng `javac --release 11`; vẫn giữ `pom.xml` cho NetBeans/Maven |
| Wi-Fi trường (HUTECH E1, 5 GHz, 802.11ax) có chặn multicast giữa các máy không? | Mạng trường thường có client isolation hoặc chặn multicast | Đã kiểm tra trên máy nhóm: IP `10.12.117.246/16`, gateway `10.12.0.254`; join thử `224.0.0.251:5353` (mDNS) và `239.255.255.250:1900` (SSDP) trên card Wi-Fi và nhận được 718 gói mDNS từ ~45+ client `10.12.x.x` (4 s) và 44 gói SSDP từ 15 client → AP có chuyển tiếp multicast giữa các máy cùng SSID. Lưu ý: profile mạng là **Public**, Windows Firewall đang chặn inbound nên phải thêm rule UDP 5030 cho profile `any` (hoặc Allow khi Windows hỏi). Cần kiểm chứng lại bằng 2 laptop chạy `RadioApp` thật và Wireshark |

## 4. Kịch bản kiểm thử (chạy loopback 1 máy, code cuối cùng)

Điều kiện chung: WAV 8000 Hz, 16-bit, mono, 4 s (`test.wav`); kênh 2 dùng WAV 11025 Hz mono (`chan2.wav`); stereo dùng 44100 Hz 2 kênh (`stereo.wav`); card `wireless_32768` (IP `10.12.117.246`); Receiver chạy trước Sender ~1 s trừ khi ghi khác. Lệnh mẫu:

```
# Receiver (stdin /dev/null khi chạy tự động)
java -cp out io.github.galaxyvn.bt04.RadioApp recv --iface wireless_32768 --duration 6 --jitter 200 --log logs/TCxx.log --csv logs/TCxx.csv
# Sender
java -cp out io.github.galaxyvn.bt04.RadioApp send ../tmp/test.wav --iface wireless_32768 --loop --duration 4
```

| mã | Mô tả | Kết quả mong đợi | Kết quả thực tế (loopback) | Đạt | File log |
|---|---|---|---|---|---|
| TC01 | Phát bình thường, jitter 200 ms, speed 1.0, 0% mất gói | Nhận đủ 201 gói, phát đúng nhịp, bộ đệm ~200 ms, không mất | `nhan=201 phat=184 mat=0 saiThuTu=0 muon=0 trung=0 saiDinhDanh=0 dem=200ms(10 khung) boQuaKhoiDong=17 rong=39` (rong sau khi Sender dừng) | Có | `logs/TC01-normal.*` |
| TC02 | Mất gói 5% (`--drop 5` phía nhận), che lỗi `on` | Mất ~5% (≈10/201), che lỗi lặp khung trước | `dropGiaLap=16`, `mat=15`, `che=15` (~7.5% mẫu 201, dao động ngẫu nhiên); bộ đệm ~200 ms khi đang phát | Có | `logs/TC02-loss5-conceal-on.*` |
| TC03 | Mất gói 5%, che lỗi `off` | Mất tương đương, phát im lặng thay vì lặp khung | `dropGiaLap=7`, `mat=7`, `che=7` (~3.5%); bộ đệm có lúc 0 ms khi khung kế chưa tới | Có | `logs/TC03-loss5-conceal-off.*` |
| TC04a | Jitter 100 ms, mất gói 5% | Bộ đệm ~100 ms | `dem=100ms(5 khung)`, `mat=8`, `che=8`, `dropGiaLap=9`, `rong=44` | Có | `logs/TC04-jitter100.*` |
| TC04b | Jitter 300 ms, mất gói 5% | Bộ đệm ~300 ms | `dem=220..280ms(11..14 khung)`, `mat=14`, `che=14`, `dropGiaLap=14`, `rong=34` | Có | `logs/TC04-jitter300.*` |
| TC04c | Jitter 500 ms, mất gói 5% | Bộ đệm ~500 ms | `dem=460..520ms(23..26 khung)`, `mat=5`, `che=5`, `dropGiaLap=5`, `rong=23` | Có | `logs/TC04-jitter500.*` |
| TC05 | Sender `--speed 2.0` (gấp đôi bitrate, ~256 kbps) | Gói đến nhanh hơn phát → bộ đệm tăng dần, độ trễ tăng | Bộ đệm tăng 200 → 680 → 1680 → 2680 → 3680 ms; `mat=0`; sau khi Sender dừng bộ đệm giảm dần | Có | `logs/TC05-speed2x.*` |
| TC06 | Sender `--speed 0.5` (nửa bitrate, ~65 kbps) | Gói đến chậm hơn phát → bộ đệm rỗng liên tục, underrun | `dem=0..20 ms`, `rong=227` trên 101 gói nhận; `mat=0` | Có | `logs/TC06-speed05x.*` |
| TC07 | Máy nhận vào giữa chừng (Sender chạy trước 2.5 s, `--loop`) | Nhận FORMAT định kỳ, tự cấu hình và phát đúng định dạng; bỏ qua DATA trước khi có FORMAT | `chuaCoDinhDang=30`, sau đó nhận FORMAT `8000 Hz, 16 bit, 1 kenh, khung 20 ms`, `phat=144`, `boQuaKhoiDong=17`, `mat=0` | Có | `logs/TC07-midjoin.*` |
| TC08 | Gói sai định danh/loại/độ dài từ chương trình khác | Bị bỏ, ghi log, đếm `saiDinhDanh` | 5 gói sai bị bỏ, log 5 dòng "Bo goi sai dinh danh..." (IP:port nguồn), `saiDinhDanh=5` | Có | `logs/TC08-invalid.*` |
| TC09 | Gửi lộn xộn: trùng seq, sai thứ tự, thiếu seq | Đếm `trung`, `saiThuTu`, phát bù/im lặng cho seq thiếu | 9 gói: `saiThuTu=2`, `trung=2`, `mat=1` (thiếu seq 5), `che=1`, `phat=5`, `boQuaKhoiDong=2` | Có | `logs/TC09-order.*` |
| TC10 | Gói đến muộn sau khi slot đã phát | Bỏ gói muộn, `muon` tăng, không phát lại | `muon=2`, CSV ghi `late`, `phat=2` | Có | `logs/TC10-late.*` |
| TC11 | Sender `--ttl 0` | Dự đoán: không ra khỏi máy gửi (router bỏ) | Loopback cùng máy vẫn nhận đủ 101 gói (`phat=76`, `boQuaKhoiDong=21`); cần đo lại giữa 2 máy khi demo | Một phần (do chạy 1 máy) | `logs/TC11-ttl0.*` |
| TC12 | WAV 44100 Hz, 16-bit, stereo (3528 byte/khung) | Tự cấu hình 2 kênh, phát đúng, chấp nhận gói > MTU | FORMAT `44100 Hz, 16 bit, 2 kenh`, 151 gói 1.42 Mbps, `mat=0`, `phat=133`, bộ đệm ~200 ms | Có | `logs/TC12-stereo*` |
| TC13 | Nâng cao: 2 kênh + chuyển kênh khi đang chạy | Kênh 1 (`239.255.3.1`, 8 kHz) → gõ `2` → nhận FORMAT kênh 2 (`239.255.3.2`, 11.025 kHz) và phát tiếp | Chuyển kênh lúc 2.2 s: log `Chuyen kenh 1 (239.255.3.1) -> 2 (239.255.3.2)`, FORMAT 11025 Hz được nhận, `nhan=204 phat=174 mat=0 chuaCoDinhDang=47 boQuaKhoiDong=20` | Có | `logs/TC13-channels.*`, `logs/TC13-send.out` |
| TC14 | Nâng cao: phát trực tiếp từ micro (`send mic`) | Receiver nhận FORMAT 16000 Hz mono, phát liên tục | FORMAT `16000 Hz, 16 bit, 1 kenh, khung 20 ms` (640 byte/khung, ~248 kbps); 99 gói gửi/nhận, `phat=83`, `mat=0` | Có | `logs/TC14-mic*` |

Lưu ý khi đo TC02–TC06: số liệu lấy từ chế độ `--drop` trong ứng dụng (mô phỏng bỏ gói), **không** thay thế clumsy theo yêu cầu mục 2.3; nhóm cần chạy lại với clumsy 5% trên máy nhận thật và ghi tỉ lệ mất thực tế.

## 5. Việc còn phải làm trước khi nộp / demo

- [ ] Chạy trên **≥ 3 máy vật lý** trong cùng LAN (ít nhất 2 máy nhận khác máy gửi): ghi hostname/IP/card mạng, chụp ảnh `ipconfig` và màn hình 3 máy; lưu vào báo cáo và `logs/`.
- [ ] Bật clumsy 5% (Drop, filter `udp.DstPort == 5030`) trên một máy nhận; ghi tỉ lệ mất thực tế và so sánh che lỗi on/off (nghe cảm nhận); chụp ảnh đồng hồ + hostname.
- [ ] Đo băng thông/tải lên của Sender bằng Task Manager hoặc Wireshark khi có 1 và 3 máy nhận; ước lượng 40 máy; so sánh unicast.
- [ ] Thử trên ≥ 2 máy: máy nhận vào giữa chừng, TTL=0, đổi địa chỉ nhóm/cổng tại chỗ (`--group`, `--port`), phát 2 kênh (một máy nghe kênh 1, một máy nghe kênh 2, chuyển kênh bằng bàn phím).
- [ ] Quay video demo ≤ 5 phút theo 3.1 (hoặc chuẩn bị trình bày tại lớp theo 3.2); upload Drive mở quyền xem, dán link vào báo cáo.
- [ ] Điền bảng thành viên (vai trò, tỉ lệ đóng góp, xác nhận), MSSV/lớp, link Git vào `BAI08-NHOM03.docx`; xuất PDF.
- [ ] Kiểm tra âm thanh thực tế khi nghe (bản loopback trên máy này không nghe cảm nhận được; chỉ xác nhận bộ đếm/định dạng/luồng dữ liệu).

## 6. Phân công dự kiến (điền lại theo thực tế nhóm)

| Thành viên | MSSV | Vai trò | Module / công việc |
|---|---|---|---|
| Phạm Gia Huy | 2380600872 | Nhóm trưởng / code chính | Protocol, Sender, Receiver, RadioApp, tài liệu, kiểm thử |
| Đặng Trường Huy | 238060... | Kiểm thử / demo | Chạy kịch bản trên máy thứ 2, Wireshark, quay video |
| Lâm Vũ Bằng | 238060... | Kiểm thử / báo cáo | Clumsy, số liệu, trả lời câu hỏi phân tích |
| Nguyễn Đức Cường | 238060... | Kiểm thử | Máy nhận thứ 3, đối chiếu bộ đếm |
