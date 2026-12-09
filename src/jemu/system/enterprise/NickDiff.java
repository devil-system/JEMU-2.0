package jemu.system.enterprise;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Replays a NICK register/memory script and dumps the token stream,
    mirroring the C++ reference harness input format. */
public class NickDiff {
    public static void main(String[] args) throws Exception {
        Enterprise ep = new Enterprise(null, "EP128");
        EnterpriseNick.tokenSink = (buf, n) -> {
            StringBuilder sb = new StringBuilder("L " + n);
            for (int i = 0; i < n; i++) sb.append(String.format(" %02X", buf[i] & 0xff));
            System.out.println(sb);
        };
        EnterpriseNick.vsyncSink = (s, slot) -> System.out.println("V " + (s ? 1 : 0) + " " + slot);
        final int[] inv = new int[1 << 24];
        for (int c = 0; c < 256; c++) inv[EnterpriseNick.toRGB(c) & 0xffffff] = c;
        EnterpriseNick.rowSink = (row, px) -> {
            StringBuilder sb = new StringBuilder("X " + row);
            for (int x = 0; x < px.length; x++) sb.append(String.format(" %02X", inv[px[x] & 0xffffff]));
            System.out.println(sb);
        };
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = in.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] t = line.split("\\s+");
            int a = Integer.parseInt(t[1], 16);
            int v = t.length > 2 ? Integer.parseInt(t[2], 16) : 0;
            switch (t[0]) {
                case "M":
                    ep.memory().videoWrite(a, v);
                    break;
                case "F":
                    for (int i = 0; i < v; i++) {
                        ep.memory().videoWrite(a + i, ((a + i) * 7 + 13) & 0xff);
                    }
                    break;
                case "P":
                    ep.nick().writePort(a, v);
                    break;
                case "R":
                    for (int i = 0; i < a; i++) ep.nick().runOneSlot();
                    break;
                case "S":
                    System.out.println("SYNC");
                    break;
            }
        }
        System.out.flush();
        System.exit(0);
    }
}
