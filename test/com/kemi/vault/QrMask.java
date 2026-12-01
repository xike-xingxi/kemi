package com.kemi.vault;
import com.kemi.vault.qr.QrEncoder;
public class QrMask {
    public static void main(String[] a) throws Exception {
        boolean[][] m = QrEncoder.encode(a[0], Integer.parseInt(a[1]), false);
        for (boolean[] row : m) {
            StringBuilder sb = new StringBuilder();
            for (boolean b : row) sb.append(b ? '#' : '.');
            System.out.println(sb);
        }
    }
}
