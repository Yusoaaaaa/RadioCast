package io.github.galaxyvn.bt04;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Random;
import java.util.TreeMap;

/** Nhan luong multicast, dem jitter buffer theo so thu tu va phat ra loa. */
final class Receiver {

    private static final Object LOCK = new Object();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private static final class Frame {

        final int seq;
        final long sentAtMs;
        final byte[] payload;
        final long recvAtMs;

        Frame(int seq, long sentAtMs, byte[] payload, long recvAtMs) {
            this.seq = seq;
            this.sentAtMs = sentAtMs;
            this.payload = payload;
            this.recvAtMs = recvAtMs;
        }
    }

    private static Protocol.Format format;
    private static int jitterMs;
    private static boolean conceal;
    private static final TreeMap<Integer, Frame> buffer = new TreeMap<>();
    private static boolean started;
    private static long playStartNs;
    private static long slot;
    private static int nextSeq = -1;
    private static int maxSeq = -1;
    private static byte[] lastPayload;
    private static SourceDataLine line;
    private static volatile boolean running = true;
    private static volatile int pendingChannel;
    private static volatile InetAddress currentGroup;
    private static volatile int currentChannel = 1;
    private static String groupPrefix = "239.255.3.";
    private static int port;
    private static NetworkInterface nif;

    private static long received, played, lost, late, duplicate, outOfOrder, invalid, badLength,
            noFormat, simulatedDrop, underrun, concealed, skippedStart;
    private static long totalBytes;
    private static boolean summaryDone;

    private static BufferedWriter logWriter;
    private static BufferedWriter csvWriter;

    private Receiver() {
    }

    static void run(String[] args) throws Exception {
        Cli cli = new Cli(args);
        String iface = cli.get("iface", null);
        String groupArg = cli.get("group", Protocol.GROUP);
        port = cli.getInt("port", Protocol.PORT);
        jitterMs = cli.getInt("jitter", 200);
        conceal = !"off".equalsIgnoreCase(cli.get("conceal", "on"));
        double dropPct = cli.getDouble("drop", 0.0);
        long durationSec = cli.getLong("duration", 0);
        int requestedChannel = cli.has("channel") ? cli.getInt("channel", 1) : -1;
        if (requestedChannel == 0 || requestedChannel < -1) {
            throw new IllegalArgumentException("--channel phai >= 1");
        }
        if (jitterMs < 100 || jitterMs > 500) {
            throw new IllegalArgumentException("--jitter phai trong khoang 100..500 ms");
        }
        groupPrefix = groupArg.substring(0, groupArg.lastIndexOf('.') + 1);
        String groupName = requestedChannel > 0 ? Protocol.addressForChannel(groupPrefix, requestedChannel) : groupArg;
        int initialChannel = requestedChannel > 0 ? requestedChannel : channelFromGroup(groupName);
        currentChannel = initialChannel;

        if (cli.has("log")) {
            logWriter = openWriter(cli.get("log", ""));
        }
        if (cli.has("csv")) {
            csvWriter = openWriter(cli.get("csv", ""));
            csvWriter.write("seq,send_ms,recv_ms,status");
            csvWriter.newLine();
            csvWriter.flush();
        }

        nif = Protocol.chooseInterface(iface);
        currentGroup = InetAddress.getByName(groupName);
        MulticastSocket ms = Protocol.openReceiver(nif, groupName, port);

        System.out.println("[Nhan] lang nghe " + groupName + ":" + port + " | kenh=" + initialChannel
                + " | card=" + nif.getName()
                + " | jitter=" + jitterMs + " ms | che loi=" + (conceal ? "lap khung truoc" : "im lang")
                + " | drop gia lap=" + dropPct + "% | thoi gian=" + (durationSec > 0 ? durationSec + " s" : "vo han"));
        System.out.println("[Kenh] Nhap so kenh (vi du 1 hoac 2) + Enter de chuyen kenh khi dang chay.");

        Runtime.getRuntime().addShutdownHook(new Thread(Receiver::printSummary));

        startKeyboard();
        String switchSpec = cli.get("switch", "");
        if (!switchSpec.isEmpty()) {
            String[] parts = switchSpec.split("@");
            int switchChannel = Integer.parseInt(parts[0]);
            long switchSec = parts.length > 1 ? Long.parseLong(parts[1]) : 5;
            if (switchChannel < 1) {
                throw new IllegalArgumentException("--switch <kenh>@<giay>: kenh phai >= 1");
            }
            Thread timer = new Thread(() -> {
                try {
                    Thread.sleep(switchSec * 1000L);
                    if (running) {
                        pendingChannel = switchChannel;
                    }
                } catch (InterruptedException ignored) {
                }
            }, "auto-switch");
            timer.setDaemon(true);
            timer.start();
        }
        Random rnd = new Random();
        Thread net = new Thread(() -> receiveLoop(ms, rnd, dropPct), "receiver-net");
        net.setDaemon(true);
        net.start();

        long startNs = System.nanoTime();
        try {
            playoutLoop(durationSec, startNs);
        } finally {
            running = false;
            ms.leaveGroup(new InetSocketAddress(currentGroup, port), nif);
            ms.close();
            printSummary();
        }
    }

    private static int channelFromGroup(String group) {
        int dot = group.lastIndexOf('.');
        if (dot >= 0 && group.length() > dot + 1 && group.substring(dot + 1).matches("\\d+")) {
            return Integer.parseInt(group.substring(dot + 1));
        }
        return 1;
    }

    private static void startKeyboard() {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(System.in))) {
                String line;
                while (running && (line = r.readLine()) != null) {
                    line = line.trim();
                    if (line.matches("\\d+") && Integer.parseInt(line) >= 1) {
                        pendingChannel = Integer.parseInt(line);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "keyboard");
        t.setDaemon(true);
        t.start();
    }

    private static void switchChannel(MulticastSocket ms, int channel) throws IOException {
        InetAddress old = currentGroup;
        InetAddress next = InetAddress.getByName(Protocol.addressForChannel(groupPrefix, channel));
        ms.leaveGroup(new InetSocketAddress(old, port), nif);
        ms.joinGroup(new InetSocketAddress(next, port), nif);
        synchronized (LOCK) {
            format = null;
            buffer.clear();
            started = false;
            nextSeq = -1;
            maxSeq = -1;
            lastPayload = null;
            slot = 0;
            if (line != null) {
                line.stop();
                line.close();
                line = null;
            }
        }
        logEvent("Chuyen kenh " + currentChannel + " (" + old.getHostAddress() + ") -> "
                + channel + " (" + next.getHostAddress() + ")");
        currentGroup = next;
        currentChannel = channel;
    }

    private static BufferedWriter openWriter(String file) throws IOException {
        Path p = Paths.get(file);
        if (p.getParent() != null) {
            Files.createDirectories(p.getParent());
        }
        return Files.newBufferedWriter(p, StandardCharsets.UTF_8);
    }

    private static void receiveLoop(MulticastSocket ms, Random rnd, double dropPct) {
        byte[] buf = new byte[65535];
        while (running) {
            int want = pendingChannel;
            if (want > 0) {
                pendingChannel = 0;
                if (want != currentChannel) {
                    try {
                        switchChannel(ms, want);
                    } catch (IOException e) {
                        logEvent("Loi chuyen kenh: " + e.getMessage());
                    }
                }
            }
            DatagramPacket dp = new DatagramPacket(buf, buf.length);
            try {
                ms.receive(dp);
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (running) {
                    logEvent("Loi nhan goi: " + e.getMessage());
                }
                break;
            }
            int len = dp.getLength();
            String src = dp.getAddress().getHostAddress() + ":" + dp.getPort();
            Protocol.Packet p = Protocol.parse(buf, len);
            if (p == null) {
                synchronized (LOCK) {
                    invalid++;
                }
                logEvent("Bo goi sai dinh danh tu " + src + " (" + len + " byte)");
                continue;
            }
            if (p.type == Protocol.TYPE_FORMAT) {
                handleFormat(p.format);
            } else if (p.type == Protocol.TYPE_DATA) {
                handleData(p, buf, src, rnd, dropPct);
            }
        }
    }

    private static void handleFormat(Protocol.Format f) {
        synchronized (LOCK) {
            if (format != null && format.same(f)) {
                return;
            }
            format = f;
            buffer.clear();
            started = false;
            nextSeq = -1;
            maxSeq = -1;
            slot = 0;
            lastPayload = null;
            if (line != null) {
                line.stop();
                line.close();
            }
            line = openLine(f);
            System.out.println("[Dinh dang] " + f.describe());
            logEvent("Dinh dang: " + f.describe());
        }
    }

    private static SourceDataLine openLine(Protocol.Format f) {
        AudioFormat af = new AudioFormat(f.sampleRate, f.bits, f.channels, true, false);
        try {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, af);
            if (!AudioSystem.isLineSupported(info)) {
                logEvent("Khong co thiet bi am thanh phu hop, chay che do khong am thanh");
                return null;
            }
            SourceDataLine l = (SourceDataLine) AudioSystem.getLine(info);
            l.open(af, f.frameBytes() * 8);
            l.start();
            return l;
        } catch (Exception e) {
            logEvent("Khong mo duoc loa (" + e.getMessage() + "), chay che do khong am thanh");
            return null;
        }
    }

    private static void handleData(Protocol.Packet p, byte[] buf, String src, Random rnd, double dropPct) {
        long nowMs = System.currentTimeMillis();
        synchronized (LOCK) {
            if (format == null) {
                noFormat++;
                return;
            }
            int expected = format.frameBytes();
            if (p.payloadLen != expected) {
                badLength++;
                logEvent("Bo goi DATA sai do dai tu " + src + ": " + p.payloadLen + " != " + expected);
                return;
            }
            received++;
            totalBytes += p.payloadLen;
            if (dropPct > 0 && rnd.nextDouble() * 100.0 < dropPct) {
                simulatedDrop++;
                writeCsv(p.seq, p.sentAtMs, nowMs, "drop");
                return;
            }
            if (p.seq > maxSeq) {
                maxSeq = p.seq;
            } else if (p.seq < maxSeq) {
                outOfOrder++;
            }
            if (started && p.seq < nextSeq) {
                late++;
                writeCsv(p.seq, p.sentAtMs, nowMs, "late");
                return;
            }
            if (buffer.containsKey(p.seq)) {
                duplicate++;
                writeCsv(p.seq, p.sentAtMs, nowMs, "dup");
                return;
            }
            byte[] payload = Arrays.copyOfRange(buf, p.payloadOffset, p.payloadOffset + p.payloadLen);
            buffer.put(p.seq, new Frame(p.seq, p.sentAtMs, payload, nowMs));
            writeCsv(p.seq, p.sentAtMs, nowMs, "recv");
            if (!started) {
                started = true;
                playStartNs = System.nanoTime() + jitterMs * 1_000_000L;
                slot = 0;
                LOCK.notifyAll();
            }
        }
    }

    private static void playoutLoop(long durationSec, long startNs) throws InterruptedException {
        long endNs = durationSec > 0 ? startNs + durationSec * 1_000_000_000L : Long.MAX_VALUE;
        long lastStatusNs = System.nanoTime();
        while (running && System.nanoTime() < endNs) {
            byte[] out = null;
            SourceDataLine l;
            synchronized (LOCK) {
                if (format == null || !started) {
                    LOCK.wait(100);
                } else if (nextSeq < 0) {
                    long waitNs = playStartNs - System.nanoTime();
                    if (waitNs > 0) {
                        LOCK.wait(waitNs / 1_000_000L, (int) (waitNs % 1_000_000L));
                    } else if (buffer.isEmpty()) {
                        LOCK.wait(50);
                    } else {
                        // Bo cac khung cu nhat de bat dau phat gan live edge, chi giu dung kich thuoc jitter buffer.
                        int targetFrames = Math.max(1, jitterMs / format.frameMs);
                        while (buffer.size() > targetFrames) {
                            buffer.pollFirstEntry();
                            skippedStart++;
                        }
                        nextSeq = buffer.firstKey();
                        slot = 0;
                    }
                } else {
                    long slotNs = playStartNs + (long) (slot * format.frameMs) * 1_000_000L;
                    long waitNs = slotNs - System.nanoTime();
                    if (waitNs > 0) {
                        LOCK.wait(waitNs / 1_000_000L, (int) (waitNs % 1_000_000L));
                    } else {
                        slot++;
                        int frameBytes = format.frameBytes();
                        Frame f = buffer.remove(nextSeq);
                        if (f != null) {
                            out = f.payload;
                            lastPayload = out;
                            played++;
                            nextSeq++;
                        } else if (!buffer.isEmpty()) {
                            lost++;
                            concealed++;
                            out = conceal && lastPayload != null ? lastPayload : new byte[frameBytes];
                            nextSeq++;
                        } else {
                            underrun++;
                            out = new byte[frameBytes];
                        }
                    }
                }
                l = line;
            }
            if (out != null && l != null) {
                l.write(out, 0, out.length);
            }
            long now = System.nanoTime();
            if (now - lastStatusNs >= 1_000_000_000L) {
                printStatus();
                lastStatusNs = now;
            }
        }
    }

    private static void printStatus() {
        synchronized (LOCK) {
            int buffered = format == null ? 0 : buffer.size();
            int bufMs = format == null ? 0 : buffered * format.frameMs;
            System.out.printf("[Nhan] nhan=%d phat=%d mat=%d saiThuTu=%d muon=%d trung=%d saiDinhDanh=%d dem=%dms(%d khung) rong=%d che=%d%n",
                    received, played, lost, outOfOrder, late, duplicate, invalid, bufMs, buffered, underrun, concealed);
        }
    }

    private static void printSummary() {
        synchronized (LOCK) {
            if (summaryDone) {
                return;
            }
            summaryDone = true;
            String summary = String.format(
                    "TONG KET: nhan=%d phat=%d mat=%d saiThuTu=%d muon=%d trung=%d saiDinhDanh=%d saiDoDai=%d chuaCoDinhDang=%d dropGiaLap=%d rong=%d che=%d boQuaKhoiDong=%d tongByte=%d",
                    received, played, lost, outOfOrder, late, duplicate, invalid, badLength, noFormat,
                    simulatedDrop, underrun, concealed, skippedStart, totalBytes);
            System.out.println();
            System.out.println(summary);
            if (logWriter != null) {
                try {
                    logWriter.write(LocalTime.now().format(TIME) + " " + summary);
                    logWriter.newLine();
                    logWriter.flush();
                    logWriter.close();
                } catch (IOException ignored) {
                }
                logWriter = null;
            }
            if (csvWriter != null) {
                try {
                    csvWriter.flush();
                    csvWriter.close();
                } catch (IOException ignored) {
                }
                csvWriter = null;
            }
        }
    }

    private static void writeCsv(int seq, long sendMs, long recvMs, String status) {
        if (csvWriter == null) {
            return;
        }
        try {
            csvWriter.write(seq + "," + sendMs + "," + recvMs + "," + status);
            csvWriter.newLine();
            csvWriter.flush();
        } catch (IOException ignored) {
        }
    }

    private static void logEvent(String msg) {
        String line = LocalTime.now().format(TIME) + " " + msg;
        System.out.println("[" + line + "]");
        synchronized (LOCK) {
            if (logWriter != null) {
                try {
                    logWriter.write(line);
                    logWriter.newLine();
                    logWriter.flush();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
