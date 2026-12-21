package io.github.galaxyvn.bt04;

import java.net.InetAddress;
import java.net.InetSocketAddress;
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

    // 4 magic + 1 type + 4 sampleRate + 2 bits + 2 channels + 2 frameMs
    static final int FORMAT_LEN = 15;
    // 4 magic + 1 type + 4 seq + 8 sendTimeMs
    static final int DATA_HEAD = 17;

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

    /** Tra ve null neu sai dinh danh, khong du byte hoac loai goi la. */
    static Packet parse(byte[] buf, int len) {
        if (len < MAGIC.length + 1) {
            return null;
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (buf[i] != MAGIC[i]) {
                return null;
            }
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

    static void listInterfaces() {
        List<NetworkInterface> list = usableInterfaces();
        if (list.isEmpty()) {
            System.out.println("Khong tim thay card mang nao ho tro multicast.");
            return;
        }
        for (NetworkInterface ni : list) {
            System.out.println(ni.getName() + " - " + ni.getDisplayName() + " " + ipv4List(ni));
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

    /** Chon card theo ten/displayName; bo trong thi lay card dau tien hop le. */
    static NetworkInterface chooseInterface(String name) throws Exception {
        List<NetworkInterface> list = usableInterfaces();
        if (list.isEmpty()) {
            throw new IllegalStateException("Khong co card mang nao ho tro multicast.");
        }
        if (name == null || name.isEmpty()) {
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

    static MulticastSocket openSender(NetworkInterface nif, int ttl) throws Exception {
        MulticastSocket out = new MulticastSocket();
        out.setNetworkInterface(nif);
        out.setTimeToLive(ttl);
        return out;
    }
}
