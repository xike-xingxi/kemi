package com.kemi.vault;
import com.kemi.vault.qr.QrEncoder;
public class QrText {
    public static void main(String[] a) throws Exception {
        String text = a.length > 0 ? a[0] : "hello kemi";
        boolean[][] m = QrEncoder.encode(text);
        System.out.println("MINE " + m.length);
        for (boolean[] row : m) {
            StringBuilder sb = new StringBuilder();
            for (boolean b : row) sb.append(b ? '#' : '.');
            System.out.println(sb);
        }
    }
}
