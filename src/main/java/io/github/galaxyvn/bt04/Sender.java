package io.github.galaxyvn.bt04;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.TargetDataLine;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Gui am thanh len nhom multicast theo nhip bitrate.
 * Moi input la mot kenh: 1 input -> kenh 1 (group .1); 2 input -> kenh 1 (.1) va kenh 2 (.2).
 * Input co the la duong dan WAV hoac tu khoa "mic" (TargetDataLine).
 */
final class Sender {

    private static final int MIC_RATE = 16000;

    private Sender() {
    }

    static void run(String[] args) throws Exception {
        Cli cli = new Cli(args, "loop");
        if (cli.positional.isEmpty()) {
            System.out.println("Thieu input (duong dan tep WAV hoac 'mic').");
            System.out.println("Cach dung: java -cp out io.github.galaxyvn.bt04.RadioApp send <file.wav|mic> [<file2.wav|mic>] [tuy chon]");
            return;
        }
        if (cli.positional.size() > 2) {
            throw new IllegalArgumentException("Toi da 2 kenh (2 input)");
        }
        String iface = cli.get("iface", null);
        String group = cli.get("group", Protocol.GROUP);
        int port = cli.getInt("port", Protocol.PORT);
        int ttl = cli.getInt("ttl", Protocol.DEFAULT_TTL);
        int frameMs = cli.getInt("frame-ms", 20);
        double speed = cli.getDouble("speed", 1.0);
        double dropPct = cli.getDouble("drop", 0.0);
        long durationSec = cli.getLong("duration", 0);
        boolean loop = cli.has("loop");
        String relaySpec = cli.get("relay", "").trim();
        String unicastSpec = cli.get("unicast", "").trim();
        String room = cli.get("room", Protocol.DEFAULT_ROOM).trim();
        if (frameMs <= 0) {
            throw new IllegalArgumentException("--frame-ms phai > 0");
        }
        if (speed <= 0) {
            throw new IllegalArgumentException("--speed phai > 0");
        }
        if (!relaySpec.isEmpty() && !unicastSpec.isEmpty()) {
            throw new IllegalArgumentException("Chi chon mot trong --relay hoac --unicast");
        }
        if (!relaySpec.isEmpty() && !Protocol.validRoom(room)) {
            throw new IllegalArgumentException("--room chi gom 1..32 ky tu a-z A-Z 0-9 _ . -");
        }
        if (!unicastSpec.isEmpty() && cli.positional.size() > 1) {
            throw new IllegalArgumentException("--unicast truc tiep chi ho tro 1 kenh; 2 kenh hay dung --relay hoac multicast");
        }

        NetworkInterface nif = null;
        List<InetSocketAddress> unicastTargets = new ArrayList<>();
        InetSocketAddress relayAddr = null;
        if (!relaySpec.isEmpty()) {
            relayAddr = parseRelay(relaySpec, port);
        } else if (!unicastSpec.isEmpty()) {
            unicastTargets = parseTargets(unicastSpec, port);
        } else {
            nif = Protocol.chooseInterface(iface);
        }
        boolean multi = cli.positional.size() > 1;
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < cli.positional.size(); i++) {
            int channel = i + 1;
            String input = cli.positional.get(i);
            String address = multi ? Protocol.addressForChannel(group, channel) : group;
            String csvPath = null;
            if (cli.has("csv")) {
                String base = cli.get("csv", "");
                if (multi) {
                    int dot = base.lastIndexOf('.');
                    csvPath = dot > 0 ? base.substring(0, dot) + "-ch" + channel + base.substring(dot) : base + "-ch" + channel;
                } else {
                    csvPath = base;
                }
            }
            String tag = multi ? "[Gui kenh " + channel + "]" : "[Gui]";
            ChannelSender sender = new ChannelSender(tag, input, channel, address, port, ttl, frameMs, speed,
                    dropPct, durationSec, loop, nif, csvPath, unicastTargets, relayAddr, room);
            Thread t = new Thread(sender::run, "sender-ch" + channel);
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            t.join();
        }
    }

    private static InetSocketAddress parseRelay(String spec, int defaultPort) {
        int colon = spec.lastIndexOf(':');
        String host = colon > 0 ? spec.substring(0, colon) : spec;
        int p = colon > 0 ? Integer.parseInt(spec.substring(colon + 1)) : defaultPort;
        if (p < 1 || p > 65535) {
            throw new IllegalArgumentException("Cong relay phai trong khoang 1..65535");
        }
        InetSocketAddress addr = new InetSocketAddress(host, p);
        if (addr.isUnresolved()) {
            throw new IllegalArgumentException("Khong phan giai duoc dia chi relay: " + host);
        }
        return addr;
    }

    private static List<InetSocketAddress> parseTargets(String spec, int defaultPort) {
        List<InetSocketAddress> list = new ArrayList<>();
        if (spec == null || spec.trim().isEmpty()) {
            return list;
        }
        for (String part : spec.split("[,;]")) {
            String item = part.trim();
            if (item.isEmpty()) {
                continue;
            }
            int colon = item.lastIndexOf(':');
            String host = colon > 0 ? item.substring(0, colon) : item;
            int p = colon > 0 ? Integer.parseInt(item.substring(colon + 1)) : defaultPort;
            if (p < 1 || p > 65535) {
                throw new IllegalArgumentException("Cong unicast phai trong khoang 1..65535: " + item);
            }
            InetSocketAddress addr = new InetSocketAddress(host, p);
            if (addr.isUnresolved()) {
                throw new IllegalArgumentException("Khong phan giai duoc dia chi unicast: " + host);
            }
            list.add(addr);
        }
        return list;
    }

    private interface AudioSource extends AutoCloseable {

        Protocol.Format format();

        /** Doc day mot khung; tra ve 0 khi het du lieu. */
        int readFrame(byte[] frame) throws IOException;

        /** Mo lai tu dau (chi WAV); tra ve false neu khong ho tro lap. */
        boolean rewind() throws Exception;

        @Override
        void close();
    }

    private static final class WavSource implements AudioSource {

        private final File file;
        private final int frameMs;
        private AudioInputStream in;

        WavSource(File file, int frameMs) throws Exception {
            this.file = file;
            this.frameMs = frameMs;
            this.in = openPcm(file);
        }

        @Override
        public Protocol.Format format() {
            AudioFormat af = in.getFormat();
            return new Protocol.Format((int) af.getSampleRate(), 16, af.getChannels(), frameMs);
        }

        @Override
        public int readFrame(byte[] frame) throws IOException {
            int total = 0;
            while (total < frame.length) {
                int n = in.read(frame, total, frame.length - total);
                if (n < 0) {
                    break;
                }
                total += n;
            }
            if (total == 0) {
                return 0;
            }
            if (total < frame.length) {
                Arrays.fill(frame, total, frame.length, (byte) 0);
            }
            return total;
        }

        @Override
        public boolean rewind() throws Exception {
            in.close();
            in = openPcm(file);
            return true;
        }

        @Override
        public void close() {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static final class MicSource implements AudioSource {

        private final TargetDataLine line;
        private final Protocol.Format format;

        MicSource(int frameMs) throws Exception {
            format = new Protocol.Format(MIC_RATE, 16, 1, frameMs);
            AudioFormat af = new AudioFormat(MIC_RATE, 16, 1, true, false);
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, af);
            if (!AudioSystem.isLineSupported(info)) {
                throw new IllegalStateException("Khong co micro ho tro 16000 Hz, 16 bit, mono");
            }
            line = (TargetDataLine) AudioSystem.getLine(info);
            line.open(af, format.frameBytes() * 4);
            line.start();
        }

        @Override
        public Protocol.Format format() {
            return format;
        }

        @Override
        public int readFrame(byte[] frame) throws IOException {
            int total = 0;
            while (total < frame.length) {
                int n = line.read(frame, total, frame.length - total);
                if (n < 0) {
                    break;
                }
                total += n;
            }
            return total;
        }

        @Override
        public boolean rewind() {
            return false;
        }

        @Override
        public void close() {
            line.stop();
            line.close();
        }
    }

    private static AudioSource openSource(String input, int frameMs) throws Exception {
        if ("mic".equalsIgnoreCase(input)) {
            return new MicSource(frameMs);
        }
        File file = new File(input);
        if (!file.isFile()) {
            throw new IllegalArgumentException("Khong tim thay tep: " + file.getPath());
        }
        return new WavSource(file, frameMs);
    }

    private static final class ChannelSender implements Runnable {

        private final String tag;
        private final String input;
        private final int channel;
        private final String group;
        private final int port;
        private final int ttl;
        private final int frameMs;
        private final double speed;
        private final double dropPct;
        private final long durationSec;
        private final boolean loop;
        private final NetworkInterface nif;
        private final String csvPath;
        private final List<InetSocketAddress> unicastTargets;
        private final InetSocketAddress relayAddr;
        private final String room;
        private final Object sendLock = new Object();

        ChannelSender(String tag, String input, int channel, String group, int port, int ttl, int frameMs,
                double speed, double dropPct, long durationSec, boolean loop, NetworkInterface nif, String csvPath,
                List<InetSocketAddress> unicastTargets, InetSocketAddress relayAddr, String room) {
            this.tag = tag;
            this.input = input;
            this.channel = channel;
            this.group = group;
            this.port = port;
            this.ttl = ttl;
            this.frameMs = frameMs;
            this.speed = speed;
            this.dropPct = dropPct;
            this.durationSec = durationSec;
            this.loop = loop;
            this.nif = nif;
            this.csvPath = csvPath;
            this.unicastTargets = unicastTargets;
            this.relayAddr = relayAddr;
            this.room = room;
        }

        @Override
        public void run() {
            try {
                send();
            } catch (Exception e) {
                System.out.println(tag + " Loi: " + e.getMessage());
            }
        }

        private void send() throws Exception {
            DatagramSocket out = null;
            RelayRegistrar registrar = null;
            BufferedWriter csv = null;
            AudioSource source = null;
            try {
                source = openSource(input, frameMs);
                InetAddress groupAddr = null;
                if (relayAddr != null) {
                    out = new DatagramSocket();
                    // RelayRegistrar doc ACK tren cung socket: can timeout de vong dang ky
                    // thuc su lap lai moi REGISTER_INTERVAL_MS va cap nhat so may nhan.
                    out.setSoTimeout(300);
                } else if (!unicastTargets.isEmpty()) {
                    out = new DatagramSocket();
                } else {
                    out = Protocol.openSender(nif, ttl);
                    groupAddr = InetAddress.getByName(group);
                }
                Protocol.Format format = source.format();
                int frameBytes = format.frameBytes();
                if (frameBytes <= 0 || frameBytes > 60000) {
                    throw new IllegalStateException("Kich thuoc khung khong hop le: " + frameBytes + " byte");
                }
                byte[] frame = new byte[frameBytes];

                if (csvPath != null) {
                    Path p = Paths.get(csvPath);
                    if (p.getParent() != null) {
                        Files.createDirectories(p.getParent());
                    }
                    csv = Files.newBufferedWriter(p, StandardCharsets.UTF_8);
                    csv.write("seq,send_ms");
                    csv.newLine();
                }

                String dest;
                if (relayAddr != null) {
                    dest = "relay=" + relayAddr.getHostString() + ":" + relayAddr.getPort()
                            + " room=" + room + " kenh=" + channel;
                } else if (!unicastTargets.isEmpty()) {
                    dest = "dich unicast=" + unicastTargets;
                } else {
                    dest = "dich=" + group + ":" + port;
                }
                System.out.println(tag + " input=" + input + " | " + format.describe()
                        + " | " + frameBytes + " byte/khung | " + dest
                        + (nif == null ? "" : " | card=" + nif.getName() + " | TTL=" + ttl)
                        + " | speed=" + speed + " | loop=" + loop + " | drop=" + dropPct + "%");

                if (relayAddr != null) {
                    registrar = new RelayRegistrar(out, relayAddr, room, channel);
                    registrar.start();
                    if (!registrar.awaitFirstAck(1500L)) {
                        System.out.println(tag + " [Relay] Chua nhan ACK trong 1.5s; van gui tiep. Kiem tra IP/cong UDP relay.");
                    }
                }

                Random rnd = new Random();
                long startNs = System.nanoTime();
                long endNs = durationSec > 0 ? startNs + durationSec * 1_000_000_000L : Long.MAX_VALUE;
                long lastFormatNs = 0;
                long lastPrintNs = startNs;
                int seq = 0;
                long sentFrames = 0;
                long dropped = 0;
                long totalBytes = 0;

                while (true) {
                    if (System.nanoTime() >= endNs) {
                        break;
                    }
                    int got = source.readFrame(frame);
                    if (got == 0) {
                        if (!loop || !source.rewind()) {
                            break;
                        }
                        continue;
                    }

                    long now = System.nanoTime();
                    if (now - lastFormatNs >= 1_000_000_000L) {
                        byte[] fmt = Protocol.formatPacket(format);
                        transmit(out, fmt, fmt.length, groupAddr);
                        lastFormatNs = now;
                    }

                    long dueNs = startNs + (long) (seq * (frameMs * 1_000_000.0 / speed));
                    long waitNs = dueNs - System.nanoTime();
                    if (waitNs > 0) {
                        Thread.sleep(waitNs / 1_000_000L, (int) (waitNs % 1_000_000L));
                    }

                    boolean drop = dropPct > 0 && rnd.nextDouble() * 100.0 < dropPct;
                    if (drop) {
                        dropped++;
                    } else {
                        byte[] pkt = Protocol.dataPacket(seq, System.currentTimeMillis(), frame, frameBytes);
                        transmit(out, pkt, pkt.length, groupAddr);
                        sentFrames++;
                        totalBytes += frameBytes;
                        if (csv != null) {
                            csv.write(seq + "," + System.currentTimeMillis());
                            csv.newLine();
                        }
                    }
                    seq++;

                    long t = System.nanoTime();
                    if (t - lastPrintNs >= 1_000_000_000L) {
                        double sec = (t - startNs) / 1_000_000_000.0;
                        double kbps = totalBytes * 8.0 / 1000.0 / sec;
                        System.out.printf("%s seq=%d daGui=%d bo=%d %.1f kbps (%.1f giay)%n",
                                tag, seq, sentFrames, dropped, kbps, sec);
                        if (csv != null) {
                            csv.flush();
                        }
                        lastPrintNs = t;
                    }
                }

                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                System.out.printf("%s Ket thuc: daGui=%d bo=%d tongByte=%d thoiGian=%d ms%n",
                        tag, sentFrames, dropped, totalBytes, elapsedMs);
            } finally {
                if (source != null) {
                    source.close();
                }
                if (registrar != null) {
                    registrar.shutdown();
                }
                if (out != null) {
                    out.close();
                }
                if (csv != null) {
                    csv.close();
                }
            }
        }

        private void transmit(DatagramSocket out, byte[] data, int len, InetAddress groupAddr) throws IOException {
            if (relayAddr != null) {
                synchronized (sendLock) {
                    out.send(new DatagramPacket(data, len, relayAddr));
                }
                return;
            }
            if (!unicastTargets.isEmpty()) {
                for (InetSocketAddress t : unicastTargets) {
                    out.send(new DatagramPacket(data, len, t.getAddress(), t.getPort()));
                }
                return;
            }
            out.send(new DatagramPacket(data, len, groupAddr, port));
        }

        /** Gui REGISTER dinh ky (role=S) toi relay va doc ACK de biet so Receiver dang nhan. */
        private final class RelayRegistrar extends Thread {

            private final DatagramSocket socket;
            private final InetSocketAddress relay;
            private final String roomName;
            private final int regChannel;
            private final CountDownLatch firstAck = new CountDownLatch(1);
            private final byte[] regPacket;
            private volatile boolean active = true;
            private volatile boolean everAcked;
            private volatile int receiverCount = -1;

            RelayRegistrar(DatagramSocket socket, InetSocketAddress relay, String roomName, int regChannel) {
                super("relay-registrar-ch" + regChannel);
                setDaemon(true);
                this.socket = socket;
                this.relay = relay;
                this.roomName = roomName;
                this.regChannel = regChannel;
                this.regPacket = Protocol.registerPacket(Protocol.ROLE_SENDER, regChannel, roomName);
            }

            @Override
            public void run() {
                long nextSend = 0;
                byte[] ackBuf = new byte[256];
                while (active) {
                    long now = System.currentTimeMillis();
                    if (now >= nextSend) {
                        try {
                            synchronized (sendLock) {
                                socket.send(new DatagramPacket(regPacket, regPacket.length, relay));
                            }
                        } catch (IOException e) {
                            if (active) {
                                System.out.println(tag + " [Relay] Loi gui dang ky: " + e.getMessage());
                            }
                        }
                        nextSend = now + Protocol.REGISTER_INTERVAL_MS;
                    }
                    try {
                        DatagramPacket dp = new DatagramPacket(ackBuf, ackBuf.length);
                        socket.receive(dp);
                        if (!dp.getAddress().equals(relay.getAddress()) || dp.getPort() != relay.getPort()) {
                            continue;
                        }
                        Protocol.Ack ack = Protocol.parseAck(dp.getData(), dp.getLength());
                        if (ack == null || ack.channel != regChannel || !roomName.equals(ack.room)) {
                            continue;
                        }
                        boolean changed = !everAcked || receiverCount != ack.receivers;
                        everAcked = true;
                        receiverCount = ack.receivers;
                        firstAck.countDown();
                        if (changed) {
                            System.out.println(tag + " [Relay] ACK dang ky gui: room=" + roomName
                                    + " kenh=" + regChannel + " -> so may nhan=" + ack.receivers);
                        }
                    } catch (SocketTimeoutException ignored) {
                    } catch (IOException e) {
                        if (!active) {
                            break;
                        }
                    }
                }
            }

            boolean awaitFirstAck(long timeoutMs) {
                try {
                    return firstAck.await(timeoutMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }

            void shutdown() {
                active = false;
                interrupt();
                try {
                    join(800L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    /** Mo WAV va chuan hoa ve PCM_SIGNED 16-bit little-endian, giu nguyen tan so va so kenh. */
    static AudioInputStream openPcm(File file) throws Exception {
        AudioInputStream in = AudioSystem.getAudioInputStream(file);
        AudioFormat src = in.getFormat();
        AudioFormat target = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, src.getSampleRate(), 16,
                src.getChannels(), src.getChannels() * 2, src.getSampleRate(), false);
        if (src.getEncoding() == AudioFormat.Encoding.PCM_SIGNED && src.getSampleSizeInBits() == 16
                && !src.isBigEndian() && src.getChannels() == target.getChannels()
                && src.getSampleRate() == target.getSampleRate()
                && src.getFrameSize() == target.getFrameSize()) {
            return in;
        }
        try {
            AudioInputStream converted = AudioSystem.getAudioInputStream(target, in);
            in.close();
            return converted;
        } catch (IllegalArgumentException e) {
            in.close();
            throw new IllegalArgumentException("Dinh dang WAV khong ho tro (can PCM): " + src);
        }
    }
}
