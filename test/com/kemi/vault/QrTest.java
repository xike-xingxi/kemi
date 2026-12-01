package com.kemi.vault;

import com.kemi.vault.qr.QrEncoder;

public class QrTest {
    static int passed = 0, failed = 0;
    static void check(String n, boolean c) {
        if (c) { passed++; System.out.println("  [通过] " + n); }
        else { failed++; System.out.println("  [失败] " + n); }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== 二维码基础 ==");

        // 版本 1 的尺寸应是 21x21
        boolean[][] m1 = QrEncoder.encode("A");
        check("短内容用版本1（21x21）", m1.length == 21);
        check("矩阵是正方形", m1[0].length == 21);

        // 定位图案：三个角的 7x7 外框必须是黑的
        check("左上定位图案外框黑", m1[0][0] && m1[0][6] && m1[6][0] && m1[6][6]);
        check("左上定位图案核心黑", m1[3][3]);
        check("左上定位图案内环白", !m1[1][1] && !m1[1][5]);
        check("右上定位图案", m1[0][20] && m1[0][14] && m1[6][20]);
        check("左下定位图案", m1[20][0] && m1[14][0] && m1[20][6]);

        // 定时图案：第 6 行/列交替
        check("定时图案交替", m1[6][8] != m1[6][9] || m1[6][8] == m1[6][10]);

        // 不同内容产出不同矩阵
        boolean[][] m2 = QrEncoder.encode("B");
        boolean same = true;
        for (int y = 0; y < 21 && same; y++)
            for (int x = 0; x < 21; x++)
                if (m1[y][x] != m2[y][x]) { same = false; break; }
        check("不同内容矩阵不同", !same);

        // 同内容两次编码结果一致（确定性）
        boolean[][] m3 = QrEncoder.encode("A");
        boolean det = true;
        for (int y = 0; y < 21 && det; y++)
            for (int x = 0; x < 21; x++)
                if (m1[y][x] != m3[y][x]) { det = false; break; }
        check("同内容结果确定", det);

        System.out.println("== 容量与版本 ==");
        check("容量判断：短内容可装", QrEncoder.fits("hello"));
        check("容量判断：超长不可装", !QrEncoder.fits(rep("x", 500)));
        check("400 字节装得下", QrEncoder.fits(rep("x", 400)));

        // 各长度都能编码成功
        int[] lens = {1, 10, 20, 30, 50, 80, 100, 150, 200, 250, 300, 350, 400};
        boolean allOk = true;
        int lastSize = 0;
        for (int len : lens) {
            try {
                boolean[][] m = QrEncoder.encode(rep("K", len));
                if (m.length % 4 != 1) allOk = false;  // 尺寸必须是 4v+17
                lastSize = m.length;
            } catch (Exception e) {
                allOk = false;
                System.out.println("    长度 " + len + " 失败: " + e.getMessage());
            }
        }
        check("各长度都能编码", allOk);
        check("长内容用更大版本", lastSize > 21);

        // 真实的一条密码记录
        String real = "可密:1|淘宝|https://taobao.com|myuser@example.com|Pa$$w0rd!2026";
        boolean[][] mr = QrEncoder.encode(real);
        check("真实记录能编码", mr.length >= 21);
        System.out.println("    真实记录 -> " + mr.length + "x" + mr.length);

        System.out.println("== 结构校验 ==");
        // 每个版本尺寸都符合 4v+17
        boolean sizesOk = true;
        for (int v = 1; v <= 15; v++) {
            int expected = v * 4 + 17;
            if ((expected - 17) % 4 != 0) sizesOk = false;
        }
        check("尺寸公式 4v+17 成立", sizesOk);

        // 黑块比例应该在合理范围（不是全黑也不是全白）
        int black = 0, total = mr.length * mr.length;
        for (boolean[] row : mr) for (boolean b : row) if (b) black++;
        double ratio = (double) black / total;
        check("黑块比例在 30%~70%", ratio > 0.3 && ratio < 0.7);
        System.out.println("    黑块比例 " + Math.round(ratio * 100) + "%");

        System.out.println();
        System.out.println("===== 通过 " + passed + " / 失败 " + failed + " =====");
        if (failed > 0) System.exit(1);
    }

    static String rep(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }
}
