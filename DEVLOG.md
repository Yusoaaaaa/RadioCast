# DEVLOG.md – Nhật ký phát triển BT04 (Nhóm 03)

> Ngày làm: 2026-12-21 – 2026-12-22.
>
> **Phạm vi minh chứng:** mọi kết quả trong `logs/` được chạy **loopback trên một máy** (nhiều tiến trình Sender/Receiver/Relay trên cùng máy) để kiểm chứng đặc tả, luồng gói, cấu hình định dạng và bộ đếm. Nhóm chưa có điều kiện chạy thật trên 3 máy vật lý ở 3 mạng khác nhau; các bước triển khai và kết quả cần ghi khi demo nằm ở `README.md` và mục 5 báo cáo. Loopback **không** chứng minh NAT, firewall của VPS, mạng trường hay chất lượng âm thanh thực tế.

## 1. Mục tiêu và ràng buộc

- Đề nhóm 03 → BT04 (công thức `(03 % 5) + 1 = 4`): **Phát âm thanh trực tiếp (radio nội bộ)**.
- Tham số nhóm: multicast `239.255.3.1:5030`, kênh 2 `239.255.3.2:5030`; định danh `M031`; TTL 1; mất gói 5%; cổng unicast 5031.
- Yêu cầu nâng cao: phát từ micro; 2 kênh độc lập (WAV và micro); chuyển kênh khi đang chạy; che lỗi mất gói bật/tắt; điều khiển phát, loop, tốc độ, mô phỏng mất gói; ghi log/CSV.
- Ràng buộc bổ sung sau khi nhóm có 3 thành viên ở 3 mạng khác nhau:
  - Chương trình chỉ dùng thư viện chuẩn JDK 11, không dùng VPN/dịch vụ mạng ảo.
  - Giải pháp phải nêu rõ cách 3 máy ở 3 mạng kết nối được và cách chạy demo thực tế.
  - Không được ghi kết quả chưa chạy thành kết quả đã kiểm chứng.
- Thiết kế cuối dùng **Relay UDP tự viết** làm kênh kết nối giữa các mạng; **unicast trực tiếp** là chế độ tùy chọn cho mạng định tuyến được tới nhau; multicast LAN vẫn giữ làm mô hình gốc.

## 2. Kiến trúc và các thành phần

| Thành phần | Vai trò |
|---|---|
| `Protocol.java` | Hằng số nhóm, mã hoá/giải mã FORMAT/DATA/REGISTER/ACK, chọn và liệt kê card mạng, mở socket multicast/unicast. Hằng số Relay: `REGISTER_INTERVAL_MS = 2000`, `REGISTER_TTL_MS = 8000`. |
| `Cli.java` | Phân tích tham số dòng lệnh cho `list`, `send`, `recv`, `relay`. Có tham số CLI thì bỏ qua `Config`. |
| `Config.java` | Cấu hình mặc định để chạy bằng nút Run của NetBeans: chế độ, interface, input, kênh, jitter, che lỗi, tốc độ, Relay/room/cổng, log/CSV, `--switch`. |
| `Sender.java` | Đọc một hoặc hai nguồn âm thanh (`AudioSource`: WAV hoặc `mic`), chuẩn hoá PCM 16-bit LE, chia khung theo `frameMs`, phát FORMAT định kỳ, DATA theo lịch tuyệt đối `start + seq × frameMs / speed`. Hỗ trợ `--loop`, `--speed`, `--ttl`, `--drop`, `--csv`. Mỗi kênh là một `ChannelSender`. Ở chế độ Relay, lớp nội `RelayRegistrar` gửi REGISTER định kỳ và đọc ACK trên **cùng socket** với âm thanh. |
| `Receiver.java` | Nhận multicast, unicast trực tiếp (`--direct --port`) hoặc Relay (`--relay ... --room`); xác thực gói, cấu hình lại `SourceDataLine` theo FORMAT; jitter buffer `TreeMap`; phát nhịp 1 khung/`frameMs`; che lỗi lặp khung trước hoặc im lặng; đếm `mat`, `saiThuTu`, `muon`, `trung`, `saiDinhDanh`, `saiDoDai`, `chuaCoDinhDang`, `dropGiaLap`, `che`, `rong`, `boQuaKhoiDong`; chuyển kênh bằng bàn phím hoặc `--switch <kênh>@<giây>`. |
| `RelayServer.java` | Máy chủ UDP ghép cặp Sender/Receiver theo `(room, channel)`. Nhận REGISTER từ một socket thì nhớ luôn IP:port nguồn (ánh xạ NAT) và gửi ACK về đó; chuyển tiếp FORMAT/DATA từ Sender tới các Receiver đã đăng ký cùng phòng/kênh; loại mục không hoạt động quá 8 s. Ghi CSV theo giây. |
| `RadioApp.java` | Điểm vào: `list`, `send`, `recv`, `relay`; đặt `java.net.preferIPv4Stack=true` trước khi dùng mạng. |
| `pom.xml`, `bt04-radio.jar` | Project Maven (không bắt buộc vì máy kiểm thử không có Maven) và JAR chạy được đã đóng gói từ `out/`. |

### Ba chế độ mạng

1. **Multicast LAN (mặc định):** một Sender gửi tới nhóm `239.255.3.x`; nhiều Receiver cùng LAN nhận trực tiếp. Không có máy chủ trung gian.
2. **Relay UDP (chính cho 3 mạng khác nhau):** Sender và các Receiver đều chủ động gửi REGISTER ra IP công khai:cổng của Relay. Router/NAT của từng máy tự lập ánh xạ cho luồng ra, nên máy khách không cần mở cổng. Relay chuyển tiếp âm thanh theo phòng và kênh.
3. **Unicast trực tiếp (tùy chọn):** Sender gửi một bản tới từng địa chỉ `IP:port`; Receiver mở cổng cố định bằng `--direct --port`. Chỉ dành cho mạng định tuyến trực tiếp được tới nhau, không cần Relay.

Chi tiết khung gói, trường của REGISTER/ACK, sơ đồ luồng và bảng tham số ở `PROTOCOL.md`; hướng dẫn chạy ở `README.md`.

## 3. Lịch sử phát triển

1. **Bản multicast:** tạo project Maven `bt04-multicast-radio`, package `io.github.galaxyvn.bt04`; viết `Protocol`, `Cli`, `Sender`, `Receiver`, `RadioApp`; kiểm chứng TC01–TC12 bằng loopback.
2. **Nâng cao:** thêm hai kênh song song, chuyển kênh bằng bàn phím, micro (`TargetDataLine`), `--switch`, ghi log/CSV; kiểm chứng TC13–TC14.
3. **Điều chỉnh theo bối cảnh 3 mạng:** thêm giao thức đăng ký và `RelayServer`; thêm `--relay/--room` cho Sender/Receiver; thêm unicast trực tiếp (`--unicast` ở Sender, `--direct --port` ở Receiver); thêm lệnh `relay`; cập nhật `Config`, `RadioApp`, `Cli`.
4. **Tài liệu:** viết lại `README.md` (triển khai Relay trên VPS công khai, mở một cổng UDP, chạy 3 máy, kiểm thử loopback, tham số, cấu hình); viết lại `PROTOCOL.md` (REGISTER/ACK, Relay, các chế độ); cập nhật báo cáo theo kiến trúc mới.
5. **Kiểm thử:** chạy và ghi bằng chứng Relay với hai Receiver vào các thời điểm khác nhau (TC15), unicast trực tiếp hai đích (TC16), Relay hai kênh kèm chuyển kênh động (TC17). Phát hiện và sửa lỗi Sender không làm mới đăng ký sau ACK đầu (mục 4).

## 4. Thách thức kỹ thuật và cách xử lý

| Hiện tượng | Nguyên nhân | Cách xử lý / kết luận |
|---|---|---|
| `SocketException: Invalid argument: setsockopt` khi `out.setNetworkInterface(nif)` trên Windows | Chế độ dual-stack gọi `setInterface6` với card mạng, Windows từ chối trên một số interface | Đặt `java.net.preferIPv4Stack=true` trước khi dùng lớp mạng. Đã kiểm chứng hết lỗi. |
| `list` hiện nhiều adapter ảo không có IP | Lọc cũ chỉ dựa vào `isUp() && supportsMulticast()` | Yêu cầu thêm địa chỉ IPv4; mặc định chọn card có IPv4 không link-local; vẫn có `--iface`. |
| Bộ đệm ban đầu lớn hơn `--jitter` (700 ms so với 200 ms) | `openLine()` mất khoảng 300 ms ở lần đầu, gói dồn trong socket | Khi đúng thời điểm phát, bỏ khung cũ nhất để chỉ còn đúng `jitterMs / frameMs` khung (`boQuaKhoiDong`). |
| Máy không có loa hoặc line không hỗ trợ định dạng | Môi trường kiểm thử không phát âm thanh ra thiết bị | `openLine()` bắt lỗi, ghi log, vẫn chạy bộ đếm và định thời ở chế độ không âm thanh. Vì vậy không kết luận được chất lượng nghe thực tế từ log loopback. |
| Chuyển kênh khi luồng nhận đang chặn | Gọi leave/join từ luồng khác dễ tranh chấp socket | Luồng bàn phím chỉ đặt cờ; luồng nhận tự đổi kênh sau `receive()` timeout 300 ms và xoá định dạng/bộ đệm cũ. Relay chỉ cập nhật kênh đăng ký mà không cần đổi socket. |
| TTL = 0 vẫn nhận được gói trên cùng máy | Multicast loopback nội bộ không qua router; TTL chỉ giới hạn số hop | Ghi nhận đúng thực tế TC11; muốn thấy TTL ngăn ra khỏi máy phải thử giữa hai máy/router. |
| WAV 44.1 kHz stereo 20 ms có khung 3545 byte > MTU 1500 | Một khung 20 ms lớn hơn MTU Ethernet | Loopback vẫn nhận đủ nhờ phân mảnh IP; có thể giảm `--frame-ms` 5–10 ms nếu muốn tránh phân mảnh. Chưa đo trên mạng thật. |
| Máy kiểm thử không có Maven | Môi trường chỉ có JDK | Biên dịch `javac -encoding UTF-8 --release 11 -d out ...`; đóng gói `jar`; vẫn giữ `pom.xml`. |
| Không thể dùng IP riêng/LAN giữa 3 máy ở 3 mạng, và không được dùng VPN | Ba máy không cùng miền multicast/broadcast; NAT của từng mạng chặn luồng vào | Dùng Relay UDP công khai: máy khách chỉ mở kết nối UDP ra ngoài, không cần mở cổng trên máy khách hay dùng VPN. Đây là thiết kế đã cài đặt; chưa chạy thật qua VPS. |
| Relay cần biết địa chỉ trả về khi máy khách sau NAT | IP:port nội bộ không dùng được từ ngoài | Máy khách gửi REGISTER và âm thanh từ cùng socket; Relay lấy IP:port nguồn quan sát được. |
| Sender ban đầu nhận ACK `soMayNhan=1` rồi không cập nhật khi có máy thứ hai vào (TC15 ban đầu) | `RelayRegistrar` đọc ACK trên `DatagramSocket` không có timeout. Nhận ACK đầu xong thì `receive()` chặn mãi nên vòng đăng ký không lặp lại; Relay vẫn giữ Sender nhờ luồng âm thanh liên tục nên lỗi bị che | Đặt `out.setSoTimeout(300)` cho socket Relay ở Sender (`Sender.java`, nhánh `relayAddr != null`). ACK timeout liên tục được bỏ qua, cứ 2 s gửi REGISTER lại; Sender nhận ACK 1 rồi 2. Chạy lại TC15 xác nhận `dangKyGui=5`. |
| Receiver cũng có thể bắt đầu trước khi Sender phát FORMAT | Relay chỉ gửi FORMAT khi Sender phát lần kế tiếp; DATA đến trước FORMAT bị bỏ | Đếm `chuaCoDinhDang`; Receiver tự cấu hình khi FORMAT tới. Trong TC15, R2 vào muộn có `chuaCoDinhDang=24` rồi nhận/phát bình thường. |

## 5. Kiểm thử đã chạy

### Điều kiện chung

- Windows, JDK trên máy kiểm thử biên dịch với `--release 11`; âm thanh loopback qua phần mềm, không kiểm chứng bằng tai.
- WAV mẫu: `sample.wav` 8000 Hz, 16-bit, mono, khung 20 ms = 320 byte; `chan2.wav` 11025 Hz, 16-bit, mono, khung 20 ms = 440 byte; `stereo.wav` 44100 Hz, 16-bit, 2 kênh; micro giả lập/không có thiết bị thật tùy lần chạy.
- TC01–TC14 dùng bản multicast (các nhánh multicast không đổi khi thêm Relay); log được giữ nguyên. TC15, TC16, TC17 chạy trên mã nguồn cuối sau khi sửa timeout. Các file `.out.err` của TC15–TC17 có kích thước 0.
- Cột "Kết quả chính" trích từ log in ra; số liệu đầy đủ nằm trong `logs/`.

| Mã | Mục đích | Kết quả chính | File log |
|---|---|---|---|
| TC01 | Phát bình thường, jitter 200 ms, speed 1.0, 0% mất | `nhan=201 phat=184 mat=0 saiThuTu=0 muon=0 trung=0`, bộ đệm 200 ms (10 khung), `boQuaKhoiDong=17`, `rong=39` | `logs/TC01-normal*` |
| TC02 | Mất gói 5% phía nhận, che lỗi `on` | `dropGiaLap=16 mat=15 che=15` trên 201 mẫu (~7,5% do ngẫu nhiên); bộ đệm ~200 ms | `logs/TC02-loss5-conceal-on*` |
| TC03 | Mất gói 5%, che lỗi `off` | `dropGiaLap=7 mat=7 che=7`; phát im lặng, bộ đệm lúc 0 ms | `logs/TC03-loss5-conceal-off*` |
| TC04 | Jitter 100 / 300 / 500 ms, mất gói 5% | Jitter 100: `dem=100ms`, `mat=8 che=8 dropGiaLap=9 rong=44`. Jitter 300: `dem=220..280ms`, `mat=14 che=14`. Jitter 500: `dem=460..520ms`, `mat=5 che=5` | `logs/TC04-jitter*` |
| TC05 | `--speed 2.0` (khoảng 256 kbps) | Bộ đệm tăng 200 → 680 → 1680 → 2680 → 3680 ms, `mat=0`; Sender dừng thì bộ đệm giảm | `logs/TC05-speed2x*` |
| TC06 | `--speed 0.5` (khoảng 65 kbps) | Bộ đệm 0–20 ms, `rong=227` trên 101 gói nhận, `mat=0` | `logs/TC06-speed05x*` |
| TC07 | Receiver vào giữa chừng khi Sender đã chạy 2,5 s | Bỏ 30 DATA trước FORMAT; sau đó nhận FORMAT 8000 Hz, `phat=144`, `boQuaKhoiDong=17`, `mat=0` | `logs/TC07-midjoin*` |
| TC08 | Gói sai định danh/loại/độ dài | 5 gói bị bỏ và ghi log, `saiDinhDanh=5` | `logs/TC08-invalid*` |
| TC09 | Trùng seq, sai thứ tự, thiếu seq | `saiThuTu=2 trung=2 mat=1` (thiếu seq 5), `che=1 phat=5 boQuaKhoiDong=2` | `logs/TC09-order*` |
| TC10 | Gói đến muộn sau slot phát | `muon=2`, CSV ghi `late`, `phat=2`, không phát lại gói muộn | `logs/TC10-late*` |
| TC11 | Sender `--ttl 0` trên loopback | Vẫn nhận 101 gói trên cùng máy (`phat=76 boQuaKhoiDong=21`); chưa kết luận cho mạng nhiều máy | `logs/TC11-ttl0*` |
| TC12 | Stereo 44100 Hz, 16-bit | FORMAT `44100 Hz, 16 bit, 2 kenh`, 151 gói ~1,42 Mbps, `mat=0 phat=133`, bộ đệm ~200 ms | `logs/TC12-stereo*` |
| TC13 | Hai kênh multicast, chuyển kênh đang chạy | Tại 2,2 s: log `Chuyen kenh 1 (239.255.3.1) -> 2 (239.255.3.2)`, nhận FORMAT 11025 Hz; `nhan=204 phat=174 mat=0 chuaCoDinhDang=47` | `logs/TC13-channels*`, `logs/TC13-send.out` |
| TC14 | Phát từ micro (`send mic`) | FORMAT 16000 Hz, mono, 640 byte/khung (~248 kbps); 99 gói gửi/nhận, `phat=83 mat=0` | `logs/TC14-mic*` |
| TC15 | Relay loopback, R1 vào trước, R2 vào muộn ~1,5 s sau Sender, cùng phòng `demo03`, kênh 1, thời lượng relay/sender/R1/R2 = 15/10/14/10 s | Sender `daGui=501 bo=0 tongByte=160320`; ACK `soMayNhan=1` rồi `2`. Relay `dangKyGui=5 dangKyNhan=12 audioVao=511 goiChuyenTiep=511 banSao=942 byte=311658 khongCoNguoiNhan=0 goiSai=0 nguoiGuiHienTai=1 nguoiNhanHienTai=2`. R1 `nhan=501 phat=470 mat=0 rong=163 boQuaKhoiDong=31 tongByte=160320`. R2 `nhan=399 phat=362 mat=0 chuaCoDinhDang=24 rong=67 boQuaKhoiDong=37 tongByte=127680` | `logs/TC15-relay-local*` |
| TC16 | Unicast trực tiếp loopback tới hai đích `127.0.0.1:5030` và `:5031` | Sender `daGui=301 bo=0 tongByte=96320`; mỗi Receiver `nhan=301 phat=260 mat=0 saiThuTu=0 muon=0 trung=0 dropGiaLap=0 tongByte=96320` | `logs/TC16-direct-unicast*` |
| TC17 | Relay hai kênh + chuyển kênh: Sender phát `sample.wav` kênh 1 (8 kHz) và `chan2.wav` kênh 2 (11,025 kHz); R1 kênh 1 `--switch 2@5`, R2 kênh 2 | Sender mỗi kênh `daGui=401 bo=0` (ch1 128320 byte, ch2 176440 byte); ACK kênh 1 `1 → 0` khi R1 rời, kênh 2 `1 → 2` khi R1 sang. R1: FORMAT 8 kHz → đổi kênh → FORMAT 11,025 Hz, `nhan=352 phat=302 mat=0`; R2 `nhan=401 phat=365 mat=0`. Relay `audioVao=818 goiChuyenTiep=622 banSao=818 khongCoNguoiNhan=196 goiSai=0 nguoiGuiHienTai=2 nguoiNhanHienTai=2` | `logs/TC17-relay-switch*` |

Lưu ý:

- TC02–TC06 dùng `--drop`/`--conceal` mô phỏng trong ứng dụng, **không thay thế** yêu cầu dùng clumsy bên ngoài. Cần chạy lại với clumsy 5% trên máy nhận thật và ghi tỉ lệ mất thực tế.
- Trong TC15, R2 nhận ít khung hơn vì vào muộn và chạy ngắn hơn, không phải mất gói: các bộ đếm `mat`, `saiThuTu`, `muon`, `trung` đều bằng 0. `rong` là phần đệm chưa phát hết tại thời điểm tổng kết; `boQuaKhoiDong` là số khung bị bỏ lúc bắt đầu phát để giữ bộ đệm trong giới hạn jitter.
- TC15 phát hiện lỗi Sender không làm mới đăng ký sau ACK đầu; sau khi sửa `setSoTimeout`, log TC15 hiện tại là lần chạy trên mã nguồn cuối và đã được ghi đè. Lần chạy này xác nhận Sender nhận ACK 1 rồi 2, Relay ghi `dangKyGui=5`. Số liệu tin cậy là bảng trên và `logs/TC15-relay-local*` hiện có.
- TC16 chứng minh Sender gửi được cùng lúc hai bản unicast và hai Receiver nhận đủ; không chứng minh định tuyến xuyên NAT.
- TC17 chứng minh Relay tách biệt hai kênh, cập nhật ACK khi máy nhận đổi kênh; `khongCoNguoiNhan=196` là giai đoạn kênh 1 không còn Receiver sau khi R1 chuyển sang kênh 2, không phải lỗi.

### Quan sát thêm về mạng (chưa phải kết quả demo)

- IP máy nhóm trên Wi-Fi trường `10.12.117.246/16`, gateway `10.12.0.254`. Thử join mDNS `224.0.0.251:5353` và SSDP `239.255.255.250:1900` nhận được nhiều gói multicast từ các máy khác trong cùng Wi-Fi, cho thấy AP có chuyển tiếp multicast nội bộ. Profile mạng Public nên Windows Firewall phải có rule UDP 5030 thì Receiver nhận được. Kết quả này chỉ là quan sát card mạng, **không** thay thế kiểm thử hai laptop chạy chương trình thật và Wireshark.
- WiFi/4G/5G ở ba mạng khác nhau không cùng LAN multicast; NAT và client isolation thường chặn ngang hàng, nên mới chọn Relay UDP.

## 6. Khoảng trống bằng chứng và việc còn phải làm trước khi nộp/demo

- [ ] Chạy Relay trên VPS/máy chủ có IP công khai; mở UDP 5030 ở cả firewall hệ điều hành và security group của nhà cung cấp. Chụp màn hình Relay khởi động và firewall.
- [ ] Chạy Sender trên máy mạng thứ nhất, hai Receiver trên hai máy ở hai mạng khác (ví dụ Wi-Fi trường và hotspot điện thoại). Ghi hostname/IP/card, `ipconfig`, ảnh cả ba màn hình; chụp log có `dangKy` và ACK.
- [ ] Lưu bản ghi/kết quả thật vào `logs/` với tên rõ ràng (ví dụ `TC18-real-3network-*`), không ghi đè kết quả loopback; cập nhật bảng thành tích thật vào báo cáo.
- [ ] Chạy clumsy 5% (Drop, filter UDP đích 5030) trên một Receiver; so sánh che lỗi on/off và ghi tỉ lệ mất thực tế.
- [ ] Quan sát băng thông/tải Sender bằng Task Manager hoặc Wireshark khi có 1 và nhiều Receiver; ước lượng giới hạn 40 máy và so sánh unicast.
- [ ] Thử máy nhận vào giữa chừng, TTL=0 giữa hai máy, đổi địa chỉ nhóm/cổng bằng `--group`/`--port` giữa hai máy; với Relay, thử nhập sai room/kênh và khởi động lại Relay.
- [ ] Quay video demo ≤ 5 phút theo yêu cầu, upload Drive mở quyền xem, dán link vào báo cáo.
- [ ] Điền đầy đủ MSSV/lớp/xác nhận đóng góp và link Git vào báo cáo; rà soát lại tên thành viên và phân công thực tế.
- [ ] Nghe thử âm thanh thực tế trên thiết bị có loa; loopback trên máy này chưa xác nhận chất lượng nghe.

## 7. Phân công dự kiến (nhóm xác nhận lại)

| Thành viên | Vai trò | Công việc |
|---|---|---|
| Phạm Gia Huy | Nhóm trưởng / code chính | Protocol, Sender, Receiver, Relay, RadioApp/Config, tài liệu, kiểm thử loopback |
| Đặng Trường Huy | Kiểm thử / demo | Chạy kịch bản trên máy thứ hai, Wireshark, quay video |
| Lâm Vũ Bằng | Kiểm thử / báo cáo | Clumsy, đối chiếu số liệu, trả lời câu hỏi phân tích |
| Nguyễn Đức Cường | Kiểm thử | Máy nhận thứ ba, đối chiếu bộ đếm |
