package io.github.galaxyvn.bt04;

import java.io.BufferedWriter;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Relay UDP unicast chay tren may co IP cong khai.
 *
 * Sender va Receiver khong can mo cong vao/router hay dung chung mot LAN:
 * moi may chu dong gui goi REGISTER (M031 + 'R') toi relay de dang ky room + channel + vai tro.
 * Relay hoc dia chi nguon (IP:port cong cong sau NAT) tu goi dang ky, roi chuyen tiep tung goi
 * FORMAT/DATA cua Sender toi tat ca Receiver cung room + channel bang unicast.
 *
 * Tat ca goi relay nhan/gui deu bat dau bang M031. Goi la bi bo va dem vao invalidPackets.
 */
final class RelayServer {

    private static final class ChannelKey {

        final String room;
        final int channel;

        ChannelKey(String room, int channel) {
            this.room = room;
            this.channel = channel;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ChannelKey)) {
                return false;
            }
            ChannelKey k = (ChannelKey) o;
            return channel == k.channel && room.equals(k.room);
        }

        @Override
        public int hashCode() {
            return 31 * room.hashCode() + channel;
        }
    }

    private static final class ChannelState {

        /** Dia chi cong cong cua tung Receiver -> lan cuoi dang ky (ms). */
        final Map<SocketAddress, Long> receivers = new HashMap<>();
    }

    private static final class SenderBinding {

        final ChannelKey key;
        long lastSeenMs;

        SenderBinding(ChannelKey key, long lastSeenMs) {
            this.key = key;
            this.lastSeenMs = lastSeenMs;
        }
    }

    private static final class Stats {

        long registerSender;
        long registerReceiver;
        long audioIn;
        long forwardedPackets;
        long forwardedCopies;
        long forwardedBytes;
        long noReceiverPackets;
        long unknownSenderPackets;
        long invalidPackets;
        long registerInvalid;
    }

    private final Map<ChannelKey, ChannelState> channels = new HashMap<>();
    private final Map<SocketAddress, SenderBinding> senders = new HashMap<>();
    private final Stats stats = new Stats();

    private DatagramSocket socket;
    private int port;
    private long startMs;
    private BufferedWriter csv;
    private boolean summaryDone;

    private RelayServer() {
    }

    static void run(String[] args) throws Exception {
        new RelayServer().serve(args);
    }

    private void serve(String[] args) throws Exception {
        Cli cli = new Cli(args);
        port = cli.getInt("port", Protocol.PORT);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("--port phai trong khoang 1..65535");
        }
        long durationSec = cli.getLong("duration", 0);
        String csvPath = cli.get("csv", "");
        if (!csvPath.isEmpty()) {
            Path p = Paths.get(csvPath);
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            csv = Files.newBufferedWriter(p, StandardCharsets.UTF_8);
            csv.write("time_ms,active_senders,active_receivers,register_sender,register_receiver,"
                    + "audio_in,forwarded_packets,forwarded_copies,forwarded_bytes,"
                    + "no_receiver,unknown_sender,invalid");
            csv.newLine();
            csv.flush();
        }

        socket = new DatagramSocket(null);
        socket.setReuseAddress(false);
        socket.bind(new InetSocketAddress(port));
        socket.setSoTimeout(250);
        startMs = System.currentTimeMillis();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                if (socket != null) {
                    socket.close();
                }
            } catch (Exception ignored) {
            }
            printSummary();
        }, "relay-shutdown"));

        System.out.println("[Relay] UDP relay dang lang nghe 0.0.0.0:" + port + " (khong can port forwarding tren may khach)");
        for (String ip : localIpv4(port)) {
            System.out.println("[Relay]   dia chi: " + ip);
        }
        System.out.println("[Relay] Khach ket noi bang: --relay <IP>:<port> --room <room> --channel <1|2>");
        System.out.println("[Relay] Mo UDP " + port + " tren firewall/security group cua may chu. Ctrl+C de dung.");

        byte[] buf = new byte[65535];
        long endMs = durationSec > 0 ? startMs + durationSec * 1000L : Long.MAX_VALUE;
        long lastTickMs = startMs;
        try {
            while (System.currentTimeMillis() < endMs) {
                long now = System.currentTimeMillis();
                try {
                    DatagramPacket dp = new DatagramPacket(buf, buf.length);
                    socket.receive(dp);
                    handlePacket(dp, buf, now);
                } catch (SocketTimeoutException ignored) {
                }
                if (now - lastTickMs >= 1000L) {
                    tick(now, false);
                    lastTickMs = now;
                }
            }
        } catch (SocketException e) {
            // Hook dong socket khi Ctrl+C; summary duoc in trong hook.
        } finally {
            printSummary();
        }
    }

    private void handlePacket(DatagramPacket dp, byte[] buf, long now) throws IOException {
        int len = dp.getLength();
        if (len < Protocol.MAGIC.length + 1) {
            stats.invalidPackets++;
            return;
        }
        for (int i = 0; i < Protocol.MAGIC.length; i++) {
            if (buf[i] != Protocol.MAGIC[i]) {
                stats.invalidPackets++;
                return;
            }
        }
        byte type = buf[4];
        SocketAddress src = new InetSocketAddress(dp.getAddress(), dp.getPort());

        if (type == Protocol.TYPE_REGISTER) {
            Protocol.Registration reg = Protocol.parseRegister(buf, len);
            if (reg == null) {
                stats.invalidPackets++;
                stats.registerInvalid++;
                return;
            }
            ChannelKey key = new ChannelKey(reg.room, reg.channel);
            removeEndpoint(src);
            ChannelState state = channels.get(key);
            if (state == null) {
                state = new ChannelState();
                channels.put(key, state);
            }
            if (reg.role == Protocol.ROLE_SENDER) {
                senders.put(src, new SenderBinding(key, now));
                stats.registerSender++;
            } else {
                state.receivers.put(src, now);
                stats.registerReceiver++;
            }
            purgeReceivers(state, now);
            byte[] ack = Protocol.ackPacket(0, state.receivers.size(), reg.channel, reg.room);
            socket.send(new DatagramPacket(ack, ack.length, dp.getAddress(), dp.getPort()));
            return;
        }

        if (type == Protocol.TYPE_FORMAT || type == Protocol.TYPE_DATA) {
            SenderBinding binding = senders.get(src);
            if (binding == null) {
                stats.unknownSenderPackets++;
                return;
            }
            binding.lastSeenMs = now;
            ChannelState state = channels.get(binding.key);
            if (state == null) {
                stats.noReceiverPackets++;
                return;
            }
            stats.audioIn++;
            purgeReceivers(state, now);
            int copies = 0;
            for (Map.Entry<SocketAddress, Long> e : state.receivers.entrySet()) {
                InetSocketAddress dest = (InetSocketAddress) e.getKey();
                socket.send(new DatagramPacket(buf, len, dest.getAddress(), dest.getPort()));
                copies++;
            }
            if (copies == 0) {
                stats.noReceiverPackets++;
            } else {
                stats.forwardedPackets++;
                stats.forwardedCopies += copies;
                stats.forwardedBytes += (long) copies * len;
            }
            return;
        }

        // Goi ACK/loai la khong duoc phep di vao relay.
        stats.invalidPackets++;
    }

    /** Mot dia chi nguon chi co mot vai tro tai mot thoi diem. */
    private void removeEndpoint(SocketAddress src) {
        senders.remove(src);
        for (ChannelState state : channels.values()) {
            state.receivers.remove(src);
        }
    }

    private void purgeReceivers(ChannelState state, long now) {
        Iterator<Map.Entry<SocketAddress, Long>> it = state.receivers.entrySet().iterator();
        while (it.hasNext()) {
            if (now - it.next().getValue() > Protocol.REGISTER_TTL_MS) {
                it.remove();
            }
        }
    }

    private void cleanup(long now) {
        Iterator<Map.Entry<SocketAddress, SenderBinding>> sit = senders.entrySet().iterator();
        while (sit.hasNext()) {
            Map.Entry<SocketAddress, SenderBinding> e = sit.next();
            if (now - e.getValue().lastSeenMs > Protocol.REGISTER_TTL_MS) {
                sit.remove();
            }
        }
        Iterator<Map.Entry<ChannelKey, ChannelState>> cit = channels.entrySet().iterator();
        while (cit.hasNext()) {
            Map.Entry<ChannelKey, ChannelState> e = cit.next();
            purgeReceivers(e.getValue(), now);
            boolean hasSender = false;
            for (SenderBinding b : senders.values()) {
                if (b.key.equals(e.getKey())) {
                    hasSender = true;
                    break;
                }
            }
            if (e.getValue().receivers.isEmpty() && !hasSender) {
                cit.remove();
            }
        }
    }

    private void tick(long now, boolean force) {
        cleanup(now);
        long elapsed = now - startMs;
        int activeReceivers = 0;
        for (ChannelState s : channels.values()) {
            activeReceivers += s.receivers.size();
        }
        String line = String.format(
                "[Relay] %ds nguoiGui=%d nguoiNhan=%d audioVao=%d daChuyenTiep=%d banSao=%d byte=%d khongCoNguoiNhan=%d la=%d",
                elapsed / 1000, senders.size(), activeReceivers, stats.audioIn, stats.forwardedPackets,
                stats.forwardedCopies, stats.forwardedBytes, stats.noReceiverPackets, stats.invalidPackets);
        System.out.println(line);
        if (csv != null) {
            try {
                csv.write(elapsed + "," + senders.size() + "," + activeReceivers + ","
                        + stats.registerSender + "," + stats.registerReceiver + "," + stats.audioIn + ","
                        + stats.forwardedPackets + "," + stats.forwardedCopies + "," + stats.forwardedBytes + ","
                        + stats.noReceiverPackets + "," + stats.unknownSenderPackets + "," + stats.invalidPackets);
                csv.newLine();
                csv.flush();
            } catch (IOException ignored) {
            }
        }
    }

    private synchronized void printSummary() {
        if (summaryDone) {
            return;
        }
        summaryDone = true;
        long now = System.currentTimeMillis();
        cleanup(now);
        int activeReceivers = 0;
        for (ChannelState s : channels.values()) {
            activeReceivers += s.receivers.size();
        }
        String summary = String.format(
                "TONG KET RELAY: cong=%d thoiGian=%dms dangKyGui=%d dangKyNhan=%d audioVao=%d goiChuyenTiep=%d banSao=%d byte=%d khongCoNguoiNhan=%d khongRoNguoiGui=%d goiSai=%d nguoiGuiHienTai=%d nguoiNhanHienTai=%d",
                port, now - startMs, stats.registerSender, stats.registerReceiver, stats.audioIn,
                stats.forwardedPackets, stats.forwardedCopies, stats.forwardedBytes, stats.noReceiverPackets,
                stats.unknownSenderPackets, stats.invalidPackets, senders.size(), activeReceivers);
        System.out.println();
        System.out.println(summary);
        if (csv != null) {
            try {
                csv.flush();
                csv.close();
            } catch (IOException ignored) {
            }
            csv = null;
        }
    }

    private static List<String> localIpv4(int port) {
        List<String> result = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp()) {
                    continue;
                }
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a.getAddress().length == 4) {
                        String tag = Protocol.isTailscaleIp(a) ? " (Tailscale)" : "";
                        result.add(a.getHostAddress() + ":" + port + tag);
                    }
                }
            }
        } catch (SocketException ignored) {
        }
        return result;
    }
}
