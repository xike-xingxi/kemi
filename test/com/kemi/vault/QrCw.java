package com.kemi.vault;
import com.kemi.vault.qr.QrEncoder;
public class QrCw {
    public static void main(String[] a) throws Exception {
        QrEncoder.encode(a[0], 0, true);
    }
}
