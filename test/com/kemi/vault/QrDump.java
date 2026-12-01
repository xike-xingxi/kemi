package com.kemi.vault;
import com.kemi.vault.qr.QrEncoder;
import java.io.*;

public class QrDump {
    public static void main(String[] a) throws Exception {
        String text = a.length > 0 ? a[0] : "hello kemi";
        String out = a.length > 1 ? a[1] : "qr.pgm";
        boolean[][] m = QrEncoder.encode(text);
        int n = m.length, scale = 8, quiet = 4;
        int dim = (n + quiet * 2) * scale;
        StringBuilder sb = new StringBuilder();
        sb.append("P2\n").append(dim).append(" ").append(dim).append("\n1\n");
        for (int y = 0; y < n + quiet*2; y++) {
            for (int s = 0; s < scale; s++) {
                StringBuilder line = new StringBuilder();
                for (int x = 0; x < n + quiet*2; x++) {
                    int v = 1;
                    int mx = x - quiet, my = y - quiet;
                    if (mx >= 0 && mx < n && my >= 0 && my < n && m[my][mx]) v = 0;
                    for (int t = 0; t < scale; t++) line.append(v).append(' ');
                }
                sb.append(line).append('\n');
            }
        }
        FileWriter fw = new FileWriter(out);
        fw.write(sb.toString());
        fw.close();
        System.out.println("写出 " + out + " 尺寸 " + dim + "x" + dim + " (模块 " + n + "x" + n + ")");
    }
}
