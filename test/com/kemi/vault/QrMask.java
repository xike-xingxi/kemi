package com.kemi.vault;
import com.kemi.vault.qr.QrEncoder;
public class QrMask {
    public static void main(String[] a) throws Exception {
        QrEncoder.FORCE_MASK = Integer.parseInt(a[1]);
        boolean[][] m = QrEncoder.encode(a[0]);
        for (boolean[] row : m) {
            StringBuilder sb = new StringBuilder();
            for (boolean b : row) sb.append(b ? '#' : '.');
            System.out.println(sb);
        }
    }
}
