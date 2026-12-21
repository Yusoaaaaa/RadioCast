package io.github.galaxyvn.bt04;

import java.util.ArrayList;
import java.util.List;

/**
 * Cau hinh co dinh de chay truc tiep trong NetBeans (khong can truyen tham so dong lenh).
 * Sua cac hang so ben duoi roi bam Run; khi chay bang dong lenh thi cac tham so CLI van duoc uu tien.
 */
final class Config {

    // "list" = liet ke card mang, "send" = may phat, "recv" = may nhan, "relay" = may chu relay
    static final String MODE = "list";

    // Ten card mang lay tu MODE = "list"; de "" de tu chon card IPv4 dau tien (chi cho multicast)
    static final String IFACE = "";

    // Tham so nhom 03
    static final String GROUP = Protocol.GROUP;
    static final int PORT = 5030;
    static final int TTL = 1;

    // ==== Relay cong khai (khuyen nghi khi 3 may o 3 mang khac nhau) ====
    // Vi du "203.0.113.10:5030" (IP/ten mien cong khai cua may chu relay) hoac "127.0.0.1:5030" khi thu 1 may.
    // De "" neu khong dung relay. Khong can VPN hay phan mem mang ao.
    static final String RELAY = "";
    static final String ROOM = Protocol.DEFAULT_ROOM;

    // ==== Sender ====
    // Moi phan tu la duong dan WAV hoac "mic"; 1 phan tu = kenh 1, 2 phan tu = kenh 1 + kenh 2
    static final String[] SEND_INPUTS = {"lancuoi.wav"};
    // Chi dung khi RELAY = "": gui unicast truc tiep toi cac dia chi ip:port, cach nhau bang dau phay.
    static final String UNICAST_TARGETS = "";
    static final boolean LOOP = true;
    static final int FRAME_MS = 20;        // 22050 Hz mono: 441 mau = 882 byte (khong truncation, < MTU)
    static final double SPEED = 1.0;       // 1.0 binh thuong, 2.0 gap doi, 0.5 nua toc do
    static final long DURATION_SEC = 0;    // 0 = chay den khi bam Stop (Ctrl+C)

    // ==== Receiver ====
    static final int CHANNEL = 1;          // bat dau tu kenh 1 hoac 2
    static final int SWITCH_TO_CHANNEL = 0; // > 0: tu chuyen kenh sau SWITCH_AFTER_SEC giay (0 = tat)
    static final int SWITCH_AFTER_SEC = 10;
    static final int JITTER_MS = 200;      // 100..500
    static final boolean CONCEAL = true;   // true: lap khung truoc, false: im lang
    static final boolean DIRECT_RECV = false; // true: nhan unicast truc tiep, khong join multicast
    static final int LOCAL_PORT = 0;       // cong noi bo khi nhan relay (0 = he dieu hanh tu chon)

    // ==== Chung ====
    static final double DROP_PERCENT = 0.0; // gia lap mat goi (%) de thu che loi
    static final String SEND_CSV_FILE = "logs/send.csv";
    static final String LOG_FILE = "logs/recv.log";
    static final String RECV_CSV_FILE = "logs/recv.csv";
    static final String RELAY_CSV_FILE = "logs/relay.csv";

    private Config() {
    }

    static String[] toArgs() {
        List<String> a = new ArrayList<>();
        a.add(MODE);
        if ("send".equalsIgnoreCase(MODE)) {
            for (String input : SEND_INPUTS) {
                a.add(input);
            }
            if (!RELAY.isEmpty()) {
                addOpt(a, "relay", RELAY);
                addOpt(a, "room", ROOM);
            } else if (!UNICAST_TARGETS.isEmpty()) {
                addOpt(a, "unicast", UNICAST_TARGETS);
            }
            addOpt(a, "iface", IFACE);
            addOpt(a, "group", GROUP);
            a.add("--port");
            a.add(String.valueOf(PORT));
            a.add("--ttl");
            a.add(String.valueOf(TTL));
            a.add("--frame-ms");
            a.add(String.valueOf(FRAME_MS));
            a.add("--speed");
            a.add(String.valueOf(SPEED));
            if (LOOP) {
                a.add("--loop");
            }
            if (DROP_PERCENT > 0) {
                addOpt(a, "drop", String.valueOf(DROP_PERCENT));
            }
            if (DURATION_SEC > 0) {
                addOpt(a, "duration", String.valueOf(DURATION_SEC));
            }
            addOpt(a, "csv", SEND_CSV_FILE);
        } else if ("recv".equalsIgnoreCase(MODE)) {
            if (!RELAY.isEmpty()) {
                addOpt(a, "relay", RELAY);
                addOpt(a, "room", ROOM);
                if (LOCAL_PORT > 0) {
                    addOpt(a, "local-port", String.valueOf(LOCAL_PORT));
                }
            } else if (DIRECT_RECV) {
                a.add("--direct");
                a.add("--port");
                a.add(String.valueOf(PORT));
            } else {
                addOpt(a, "iface", IFACE);
                addOpt(a, "group", GROUP);
                a.add("--port");
                a.add(String.valueOf(PORT));
            }
            a.add("--channel");
            a.add(String.valueOf(CHANNEL));
            if (SWITCH_TO_CHANNEL > 0) {
                addOpt(a, "switch", SWITCH_TO_CHANNEL + "@" + SWITCH_AFTER_SEC);
            }
            a.add("--jitter");
            a.add(String.valueOf(JITTER_MS));
            if (!CONCEAL) {
                addOpt(a, "conceal", "off");
            }
            if (DROP_PERCENT > 0) {
                addOpt(a, "drop", String.valueOf(DROP_PERCENT));
            }
            if (DURATION_SEC > 0) {
                addOpt(a, "duration", String.valueOf(DURATION_SEC));
            }
            addOpt(a, "log", LOG_FILE);
            addOpt(a, "csv", RECV_CSV_FILE);
        } else if ("relay".equalsIgnoreCase(MODE)) {
            a.add("--port");
            a.add(String.valueOf(PORT));
            if (DURATION_SEC > 0) {
                addOpt(a, "duration", String.valueOf(DURATION_SEC));
            }
            addOpt(a, "csv", RELAY_CSV_FILE);
        }
        return a.toArray(new String[0]);
    }

    private static void addOpt(List<String> a, String name, String value) {
        if (value != null && !value.isEmpty()) {
            a.add("--" + name);
            a.add(value);
        }
    }
}
