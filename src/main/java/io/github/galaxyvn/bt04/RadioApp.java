package io.github.galaxyvn.bt04;

import java.util.Arrays;

/** Diem vao chung: list | send | recv. */
public final class RadioApp {

    private RadioApp() {
    }

    public static void main(String[] args) {
        // JDK tren Windows co the loi setsockopt (Invalid argument) khi setNetworkInterface o che do dual-stack.
        // Ung dung chi dung multicast IPv4 nen chon IPv4 stack ngay tu dau.
        System.setProperty("java.net.preferIPv4Stack", "true");
        if (args.length == 0) {
            args = Config.toArgs();
            System.out.println("[Config] mode=" + Config.MODE + " (sua trong Config.java neu chay khong co tham so)");
        }
        if (args.length == 0) {
            usage();
            return;
        }
        String command = args[0];
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        try {
            switch (command) {
                case "list":
                    Protocol.listInterfaces();
                    break;
                case "send":
                    Sender.run(rest);
                    break;
                case "recv":
                    Receiver.run(rest);
                    break;
                case "relay":
                    RelayServer.run(rest);
                    break;
                default:
                    usage();
            }
        } catch (Exception e) {
            System.out.println("Loi: " + e.getMessage());
        }
    }

    private static void usage() {
        System.out.println("BT04 - Radio noi bo (nhom 03) - multicast " + Protocol.GROUP + ":" + Protocol.PORT);
        System.out.println("  list");
        System.out.println("      Liet ke card mang ho tro multicast.");
        System.out.println("  send <input1> [<input2>] [--iface <ten>] [--group <ip>] [--port <n>] [--ttl <n>]");
        System.out.println("       input = file.wav hoac 'mic'; [--frame-ms <ms>] [--speed <x>] [--loop] [--drop <%>] [--duration <giay>] [--csv <file>]");
        System.out.println("       [--unicast <ip:port[,ip:port...]>]  gui unicast truc tiep (1 kenh), khong can card multicast");
        System.out.println("       [--relay <host:port> --room <room>] gui qua RelayServer de may nhan o mang khac ket noi ra Internet");
        System.out.println("  recv [--iface <ten>] [--group <ip>] [--port <n>] [--channel <k>] [--jitter <100..500>]");
        System.out.println("       [--conceal on|off] [--drop <%>] [--duration <giay>] [--log <file>] [--csv <file>]");
        System.out.println("       [--switch <kenh>@<giay>]  (tu chuyen kenh sau N giay, hoac go so kenh + Enter khi chay)");
        System.out.println("       [--direct] nhan unicast truc tiep (khong join multicast) | [--relay <host:port> --room <room>] [--local-port <n>]");
        System.out.println("  relay [--port <n>] [--duration <giay>] [--csv <file>]");
        System.out.println("       May chu UDP cong khai: chi can mo 1 cong UDP vao, khong can VPN.");
        System.out.println("  Khong truyen tham so: lay cau hinh trong Config.java (dung khi bam Run trong NetBeans).");
        System.out.println();
        Protocol.listInterfaces();
    }
}
