package io.github.galaxyvn.bt04;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.DatagramSocket;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Tham so rieng cua nhom 03 (BT04 - radio noi bo) va dinh dang goi tin.
 * Moi so nguyen gui theo thu tu byte mang (big-endian).
 */
final class Protocol {

    static final String MAGIC_TEXT = "M031";
    static final byte[] MAGIC = MAGIC_TEXT.getBytes(StandardCharsets.US_ASCII);
    static final String GROUP = "239.255.3.1";
    static final int PORT = 5000 + 10 * 3;       // 5030
    static final int FEEDBACK_PORT = PORT + 1;   // 5031, BT04 khong dung
    static final int DEFAULT_TTL = 1;
    static final double GROUP_LOSS = 0.05;       // 5% * ((3 mod 3) + 1)

    static final byte TYPE_FORMAT = 'F';
    static final byte TYPE_DATA = 'D';
    static final byte TYPE_REGISTER = 'R';
    static final byte TYPE_ACK = 'A';

    static final byte ROLE_SENDER = 'S';
    static final byte ROLE_RECEIVER = 'C';

    // 4 magic + 1 type + 4 sampleRate + 2 bits + 2 channels + 2 frameMs
    static final int FORMAT_LEN = 15;
    // 4 magic + 1 type + 4 seq + 8 sendTimeMs
    static final int DATA_HEAD = 17;
    // 4 magic + 1 type + 1 role + 1 channel + 1 roomLen + room
    static final int REGISTER_HEAD = 8;
    // 4 magic + 1 type + 1 status + 1 receivers + 1 channel + 1 roomLen + room
    static final int ACK_HEAD = 9;

    static final int MAX_CHANNEL = 2;
    static final int MAX_ROOM_LEN = 32;
    static final String DEFAULT_ROOM = "bt04-nhom03";
    static final int REGISTER_INTERVAL_MS = 2000;
    static final long REGISTER_TTL_MS = 8000;

    private Protocol() {
    }

    static final class Format {

        final int sampleRate;
        final int bits;
        final int channels;
        final int frameMs;

        Format(int sampleRate, int bits, int channels, int frameMs) {
            this.sampleRate = sampleRate;
            this.bits = bits;
            this.channels = channels;
            this.frameMs = frameMs;
        }

        int frameBytes() {
            return sampleRate * frameMs / 1000 * channels * (bits / 8);
        }

        boolean same(Format other) {
            return other != null && sampleRate == other.sampleRate && bits == other.bits
                    && channels == other.channels && frameMs == other.frameMs;
        }

        String describe() {
            return sampleRate + " Hz, " + bits + " bit, " + channels + " kenh, khung " + frameMs + " ms";
        }
    }

    static final class Packet {

        final byte type;
        final Format format;
        final int seq;
        final long sentAtMs;
        final int payloadOffset;
        final int payloadLen;

        private Packet(byte type, Format format, int seq, long sentAtMs, int payloadOffset, int payloadLen) {
            this.type = type;
            this.format = format;
            this.seq = seq;
            this.sentAtMs = sentAtMs;
            this.payloadOffset = payloadOffset;
            this.payloadLen = payloadLen;
        }
    }

    /** Goi dang ky cua Sender/Receiver gui toi relay de mo luong unicast. */
    static final class Registration {

        final byte role;
        final int channel;
        final String room;

        Registration(byte role, int channel, String room) {
            this.role = role;
            this.channel = channel;
            this.room = room;
        }
    }

    /** ACK relay tra ve: status=0 la da dang ky, receivers la so may nhan trong phong/kenh. */
    static final class Ack {

        final int status;
        final int receivers;
        final int channel;
        final String room;

        Ack(int status, int receivers, int channel, String room) {
            this.status = status;
            this.receivers = receivers;
            this.channel = channel;
            this.room = room;
        }

        boolean ok() {
            return status == 0;
        }
    }

    /** Phong chi gom chu/so/._- de an toan khi in log va lam khoa dinh tuyến. */
    static boolean validRoom(String room) {
        if (room == null || room.isEmpty() || room.length() > MAX_ROOM_LEN) {
            return false;
        }
        for (int i = 0; i < room.length(); i++) {
            char c = room.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasMagic(byte[] buf, int len) {
        if (buf == null || len < MAGIC.length + 1) {
            return false;
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (buf[i] != MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    static byte[] formatPacket(Format f) {
        ByteBuffer bb = ByteBuffer.allocate(FORMAT_LEN);
        bb.put(MAGIC).put(TYPE_FORMAT)
                .putInt(f.sampleRate).putShort((short) f.bits)
                .putShort((short) f.channels).putShort((short) f.frameMs);
        return bb.array();
    }

    static byte[] dataPacket(int seq, long nowMs, byte[] payload, int payloadLen) {
        ByteBuffer bb = ByteBuffer.allocate(DATA_HEAD + payloadLen);
        bb.put(MAGIC).put(TYPE_DATA).putInt(seq).putLong(nowMs).put(payload, 0, payloadLen);
        return bb.array();
    }

    /** M031 + 'R' + role + channel + roomLen + room(UTF-8). */
    static byte[] registerPacket(byte role, int channel, String room) {
        byte[] roomBytes = room.getBytes(StandardCharsets.UTF_8);
        ByteBuffer bb = ByteBuffer.allocate(REGISTER_HEAD + roomBytes.length);
        bb.put(MAGIC).put(TYPE_REGISTER).put(role).put((byte) channel).put((byte) roomBytes.length).put(roomBytes);
        return bb.array();
    }

    /** Tra ve null neu goi khong phai dang ky hop le. */
    static Registration parseRegister(byte[] buf, int len) {
        if (!hasMagic(buf, len) || len < REGISTER_HEAD || buf[4] != TYPE_REGISTER) {
            return null;
        }
        byte role = buf[5];
        if (role != ROLE_SENDER && role != ROLE_RECEIVER) {
            return null;
        }
        int channel = buf[6] & 0xFF;
        int roomLen = buf[7] & 0xFF;
        if (channel < 1 || channel > MAX_CHANNEL || roomLen < 1 || roomLen > MAX_ROOM_LEN
                || len != REGISTER_HEAD + roomLen) {
            return null;
        }
        String room = new String(buf, REGISTER_HEAD, roomLen, StandardCharsets.UTF_8);
        if (!validRoom(room)) {
            return null;
        }
        return new Registration(role, channel, room);
    }

    /** M031 + 'A' + status + receivers + channel + roomLen + room(UTF-8). */
    static byte[] ackPacket(int status, int receivers, int channel, String room) {
        byte[] roomBytes = room.getBytes(StandardCharsets.UTF_8);
        ByteBuffer bb = ByteBuffer.allocate(ACK_HEAD + roomBytes.length);
        bb.put(MAGIC).put(TYPE_ACK).put((byte) status).put((byte) Math.max(0, Math.min(255, receivers)))
                .put((byte) channel).put((byte) roomBytes.length).put(roomBytes);
        return bb.array();
    }

    /** Tra ve null neu goi khong phai ACK hop le. */
    static Ack parseAck(byte[] buf, int len) {
        if (!hasMagic(buf, len) || len < ACK_HEAD || buf[4] != TYPE_ACK) {
            return null;
        }
        int status = buf[5] & 0xFF;
        int receivers = buf[6] & 0xFF;
        int channel = buf[7] & 0xFF;
        int roomLen = buf[8] & 0xFF;
        if (channel < 1 || channel > MAX_CHANNEL || roomLen < 1 || roomLen > MAX_ROOM_LEN
                || len != ACK_HEAD + roomLen) {
            return null;
        }
        String room = new String(buf, ACK_HEAD, roomLen, StandardCharsets.UTF_8);
        if (!validRoom(room)) {
            return null;
        }
        return new Ack(status, receivers, channel, room);
    }

    /** Tra ve null neu sai dinh danh, khong du byte hoac loai goi la. */
    static Packet parse(byte[] buf, int len) {
        if (!hasMagic(buf, len)) {
            return null;
        }
        byte type = buf[MAGIC.length];
        ByteBuffer bb = ByteBuffer.wrap(buf, 0, len);
        if (type == TYPE_FORMAT) {
            if (len != FORMAT_LEN) {
                return null;
            }
            bb.position(MAGIC.length + 1);
            int sampleRate = bb.getInt();
            int bits = bb.getShort() & 0xFFFF;
            int channels = bb.getShort() & 0xFFFF;
            int frameMs = bb.getShort() & 0xFFFF;
            if (sampleRate <= 0 || bits <= 0 || channels <= 0 || frameMs <= 0) {
                return null;
            }
            return new Packet(type, new Format(sampleRate, bits, channels, frameMs), 0, 0, 0, 0);
        }
        if (type == TYPE_DATA) {
            if (len <= DATA_HEAD) {
                return null;
            }
            bb.position(MAGIC.length + 1);
            int seq = bb.getInt();
            long sentAtMs = bb.getLong();
            return new Packet(type, null, seq, sentAtMs, DATA_HEAD, len - DATA_HEAD);
        }
        return null;
    }

    /** Doi octet cuoi thanh so kenh: 239.255.3.1 (hoac tien to 239.255.3.) + kenh 2 -> 239.255.3.2. */
    static String addressForChannel(String groupOrPrefix, int channel) {
        int dot = groupOrPrefix.lastIndexOf('.');
        String prefix = dot >= 0 ? groupOrPrefix.substring(0, dot + 1) : groupOrPrefix + ".";
        return prefix + channel;
    }

    static List<NetworkInterface> usableInterfaces() {
        List<NetworkInterface> result = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (ni.isUp() && ni.supportsMulticast() && !ni.isLoopback() && hasIpv4(ni)) {
                    result.add(ni);
                }
            }
        } catch (SocketException e) {
            System.out.println("Khong doc duoc danh sach card mang: " + e.getMessage());
        }
        return result;
    }

    private static boolean hasIpv4(NetworkInterface ni) {
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
            if (a.getAddress().length == 4) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasRoutableIpv4(NetworkInterface ni) {
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
            if (a.getAddress().length == 4 && !a.isLinkLocalAddress() && !a.isAnyLocalAddress()) {
                return true;
            }
        }
        return false;
    }

    /** Nhan dien card ao Tailscale (IP 100.64.0.0/10 hoac ten card chua "Tailscale"). */
    static boolean isTailscale(NetworkInterface ni) {
        String dn = ni.getDisplayName();
        if (dn != null && dn.toLowerCase().contains("tailscale")) {
            return true;
        }
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
            if (isTailscaleIp(a)) {
                return true;
            }
        }
        return false;
    }

    static boolean isTailscaleIp(InetAddress a) {
        byte[] b = a.getAddress();
        if (b.length != 4) {
            return false;
        }
        int first = b[0] & 0xFF;
        int second = b[1] & 0xFF;
        return first == 100 && second >= 64 && second <= 127;
    }

    static void listInterfaces() {
        List<NetworkInterface> list = usableInterfaces();
        if (list.isEmpty()) {
            System.out.println("Khong tim thay card mang nao ho tro multicast.");
            return;
        }
        for (NetworkInterface ni : list) {
            String note = isTailscale(ni) ? " (Tailscale - dung --relay/--unicast, khong ho tro multicast)" : "";
            System.out.println(ni.getName() + " - " + ni.getDisplayName() + " " + ipv4List(ni) + note);
        }
    }

    static String ipv4List(NetworkInterface ni) {
        List<String> ips = new ArrayList<>();
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
            if (a.getAddress().length == 4) {
                ips.add(a.getHostAddress());
            }
        }
        return ips.toString();
    }

    /** Chon card theo ten/displayName; bo trong thi lay card IPv4 that dau tien (uu tien bo qua Tailscale cho multicast). */
    static NetworkInterface chooseInterface(String name) throws Exception {
        List<NetworkInterface> list = usableInterfaces();
        if (list.isEmpty()) {
            throw new IllegalStateException("Khong co card mang nao ho tro multicast.");
        }
        if (name == null || name.isEmpty()) {
            for (NetworkInterface ni : list) {
                if (hasRoutableIpv4(ni) && !isTailscale(ni)) {
                    return ni;
                }
            }
            for (NetworkInterface ni : list) {
                if (hasRoutableIpv4(ni)) {
                    return ni;
                }
            }
            return list.get(0);
        }
        for (NetworkInterface ni : list) {
            if (ni.getName().equalsIgnoreCase(name)
                    || (ni.getDisplayName() != null && ni.getDisplayName().equalsIgnoreCase(name))) {
                return ni;
            }
        }
        throw new IllegalArgumentException("Khong tim thay card mang '" + name + "'. Chay 'list' de xem.");
    }

    static MulticastSocket openReceiver(NetworkInterface nif, String group, int port) throws Exception {
        InetAddress groupAddr = InetAddress.getByName(group);
        MulticastSocket ms = new MulticastSocket(null);
        ms.setReuseAddress(true);
        ms.bind(new InetSocketAddress(port));
        ms.joinGroup(new InetSocketAddress(groupAddr, port), nif);
        ms.setSoTimeout(300);
        return ms;
    }

    /**
     * Nhan unicast truc tiep (--direct) hoac relay (--relay): bind cong UDP va khong join nhom multicast.
     * port = 0 cho phep he dieu hanh chon cong trong (nhieu Receiver tren cung mot may).
     */
    static DatagramSocket openUnicastReceiver(int port) throws Exception {
        DatagramSocket ds = new DatagramSocket(null);
        ds.setReuseAddress(true);
        ds.bind(new InetSocketAddress(port));
        ds.setSoTimeout(300);
        return ds;
    }

    static MulticastSocket openSender(NetworkInterface nif, int ttl) throws Exception {
        MulticastSocket out = new MulticastSocket();
        out.setNetworkInterface(nif);
        out.setTimeToLive(ttl);
        return out;
    }
}
