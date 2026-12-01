package com.kemi.vault;
import com.kemi.vault.qr.QrEncoder;
import java.io.*;
/** 把矩阵写成 PGM（P5 二进制），避免 P2 文本格式被 zbar 挑毛病 */
public class QrPng {
    public static void main(String[] a) throws Exception {
        String text = a[0];
        String out = a[1];
        boolean[][] m = QrEncoder.encode(text);
        int n = m.length, scale = 10, quiet = 4;
        int dim = (n + quiet * 2) * scale;
        byte[] pix = new byte[dim * dim];
        for (int y = 0; y < dim; y++) {
            for (int x = 0; x < dim; x++) {
                int mx = x / scale - quiet, my = y / scale - quiet;
                boolean black = mx >= 0 && mx < n && my >= 0 && my < n && m[my][mx];
                pix[y * dim + x] = (byte)(black ? 0 : 255);
            }
        }
        FileOutputStream fos = new FileOutputStream(out);
        fos.write(("P5\n" + dim + " " + dim + "\n255\n").getBytes());
        fos.write(pix);
        fos.close();
        System.out.println("写出 " + out + " " + dim + "x" + dim + " 模块 " + n);
    }
}
