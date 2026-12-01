package com.kemi.vault;
import com.kemi.vault.qr.QrEncoder;
public class QrCw {
    public static void main(String[] a) throws Exception {
        QrEncoder.DEBUG_CW = true;
        QrEncoder.FORCE_MASK = 0;
        QrEncoder.encode(a[0]);
    }
}
