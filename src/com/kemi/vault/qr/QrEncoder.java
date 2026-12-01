package com.kemi.vault.qr;

/**
 * QR 码编码器（字节模式，自动选版本，纠错等级 M，单块）。
 *
 * 为什么要自己写：本机是纯命令行编译，引不了 zxing 这种库。
 * 但 QR 的规范是死的，照着做就行——本实现覆盖到版本 15（约 400 字节），
 * 足够传一条密码记录。
 *
 * 参考 ISO/IEC 18004。
 */
public final class QrEncoder {

    /** 纠错等级 M 对应的每块纠错码字数、块数等参数表 */
    // 格式：[版本][ecCodewordsPerBlock, numBlocksGroup1, dataCodewordsGroup1,
    //              numBlocksGroup2, dataCodewordsGroup2]
    private static final int[][] EC_M = {
        // 版本 1 起（下标 0 占位）
        null,
        {10, 1, 16, 0, 0},
        {16, 1, 28, 0, 0},
        {26, 1, 44, 0, 0},
        {18, 2, 32, 0, 0},
        {24, 2, 43, 0, 0},
        {16, 4, 27, 0, 0},
        {18, 4, 31, 0, 0},
        {22, 2, 38, 2, 39},
        {22, 3, 36, 2, 37},
        {26, 4, 43, 1, 44},
        {30, 1, 50, 4, 51},
        {22, 6, 36, 2, 37},
        {22, 8, 37, 1, 38},
        {24, 4, 40, 5, 41},
        {24, 5, 41, 5, 42},
    };

    /** 对齐图案中心坐标（版本 1~15） */
    private static final int[][] ALIGN = {
        null,
        {},
        {6, 18},
        {6, 22},
        {6, 26},
        {6, 30},
        {6, 34},
        {6, 22, 38},
        {6, 24, 42},
        {6, 26, 46},
        {6, 28, 50},
        {6, 30, 54},
        {6, 32, 58},
        {6, 34, 62},
        {6, 26, 46, 66},
        {6, 26, 48, 70},
    };

    private final int version;
    private final int size;
    private final boolean[][] modules;    // null 表示空
    private final boolean[][] isFunction; // true 表示这是功能图案，不能覆盖
    /**
     * 测试用：固定掩码编号，-1 表示自动选。
     * 以前是 public static 可变全局，生产代码也在读——等于留了个后门开关。
     * 现在改成私有，只允许通过 encode(text, forceMask, debugCw) 这个
     * 显式入口在单次调用内传入，调用结束立即复位，生产路径恒为自动。
     */
    private static int FORCE_MASK = -1;

    private QrEncoder(int version) {
        this.version = version;
        this.size = version * 4 + 17;
        this.modules = new boolean[size][size];
        this.isFunction = new boolean[size][size];
    }

    /** 估算一段字节需要哪个版本 */
    private static int pickVersion(int byteLen) {
        for (int v = 1; v < EC_M.length; v++) {
            int cap = dataCapacityBytes(v);
            if (byteLen <= cap) return v;
        }
        return -1;
    }

    /** 某版本在字节模式下能装多少字节（含模式与长度指示符的开销） */
    private static int dataCapacityBytes(int v) {
        int[] p = EC_M[v];
        int totalDataCodewords = p[1] * p[2] + p[3] * p[4];
        int totalBits = totalDataCodewords * 8;
        // 模式指示 4 bit + 长度指示（版本 1~9 是 8 bit，10 起是 16 bit）
        int lenBits = v <= 9 ? 8 : 16;
        int overhead = 4 + lenBits;
        // 向下取整：剩余不足一整字节的部分装不下一个字符
        int cap = (totalBits - overhead) / 8;
        // 版本 10 的数据码字是 4*43+1*44 = 216，加 16 位长度，可装 254 字节
        return cap;
    }

    /**
     * 编码一段文本，返回模块矩阵。true = 黑。
     * 超出版本 10 的容量会抛异常。
     */
    public static boolean[][] encode(String text) {
        return encode(text, -1, false);
    }

    /**
     * 测试入口：可固定掩码 / 打开码字调试输出。
     * 生产代码只用 encode(String)，这两个参数恒为自动/关。
     */
    public static boolean[][] encode(String text, int forceMask, boolean debugCw) {
        FORCE_MASK = forceMask;
        DEBUG_CW = debugCw;
        try {
            return encodeInternal(text);
        } finally {
            FORCE_MASK = -1;
            DEBUG_CW = false;
        }
    }

    private static boolean[][] encodeInternal(String text) {
        if (text == null) text = "";
        byte[] data;
        try {
            data = text.getBytes("UTF-8");
        } catch (Exception e) {
            data = text.getBytes();
        }

        int v = pickVersion(data.length);
        if (v < 0) {
            throw new IllegalArgumentException(
                "内容太长（" + data.length + " 字节），本编码器最多支持 409 字节");
        }

        QrEncoder qr = new QrEncoder(v);
        qr.drawFunctionPatterns();
        qr.drawData(data);
        qr.applyMaskAndFormat();
        return qr.modules;
    }

    /** 内容放得下吗 */
    public static boolean fits(String text) {
        try {
            byte[] data = text.getBytes("UTF-8");
            return pickVersion(data.length) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------- 功能图案 ----------------

    private void drawFunctionPatterns() {
        // 定位图案（三个角）
        drawFinder(0, 0);
        drawFinder(size - 7, 0);
        drawFinder(0, size - 7);

        // 定时图案
        for (int i = 8; i < size - 8; i++) {
            setFunction(6, i, i % 2 == 0);
            setFunction(i, 6, i % 2 == 0);
        }

        // 对齐图案
        if (ALIGN[version] != null) {
            int[] pos = ALIGN[version];
            for (int a : pos) {
                for (int b : pos) {
                    // 跳过跟定位图案重叠的三个角
                    if ((a == 6 && b == 6)
                            || (a == 6 && b == size - 7)
                            || (a == size - 7 && b == 6)) {
                        continue;
                    }
                    drawAlign(a, b);
                }
            }
        }

        // 固定的黑点
        setFunction(8, size - 8, true);

        // 预留格式信息位置
        reserveFormatAreas();

        // 版本信息（版本 7 起才有）
        if (version >= 7) {
            drawVersionInfo();
        }
    }

    private void drawFinder(int x, int y) {
        for (int dy = -1; dy <= 7; dy++) {
            for (int dx = -1; dx <= 7; dx++) {
                int xx = x + dx, yy = y + dy;
                if (xx < 0 || xx >= size || yy < 0 || yy >= size) continue;
                boolean black;
                if (dx >= 0 && dx <= 6 && dy >= 0 && dy <= 6) {
                    // 7x7：外框黑，中间白，核心 3x3 黑
                    boolean outer = (dx == 0 || dx == 6 || dy == 0 || dy == 6);
                    boolean core = (dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4);
                    black = outer || core;
                } else {
                    // 分隔符（白）
                    black = false;
                }
                setFunction(xx, yy, black);
            }
        }
    }

    private void drawAlign(int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int xx = cx + dx, yy = cy + dy;
                if (xx < 0 || xx >= size || yy < 0 || yy >= size) continue;
                boolean black = Math.max(Math.abs(dx), Math.abs(dy)) != 1;
                setFunction(xx, yy, black);
            }
        }
    }

    private void reserveFormatAreas() {
        // setFunction 的签名是 (x, y, black)，x 是列、y 是行。
        // 这里要预留的是行 8 和列 8 上的格子，用 (row, col) 明确写出来免得搞反。
        // 第一份：绕左上定位图案
        for (int c = 0; c <= 8; c++) {
            if (c == 6) continue;              // 第 6 列是定时图案，已经是功能区
            if (!isFunction[8][c]) setFunction(c, 8, false);       // 行8，列c
        }
        for (int r = 0; r <= 8; r++) {
            if (r == 6) continue;
            if (!isFunction[r][8]) setFunction(8, r, false);       // 列8，行r
        }
        // 第二份：右上（行8 右侧 8 格）+ 左下（列8 底部 7 格）
        for (int i = 0; i < 8; i++) {
            int c = size - 1 - i;
            if (!isFunction[8][c]) setFunction(c, 8, false);
        }
        for (int i = 0; i < 7; i++) {
            int r = size - 1 - i;
            if (!isFunction[r][8]) setFunction(8, r, false);
        }
    }

    private void drawVersionInfo() {
        int bits = versionInfoBits(version);
        for (int i = 0; i < 18; i++) {
            boolean bit = ((bits >> i) & 1) == 1;
            int a = size - 11 + (i % 3);
            int b = i / 3;
            setFunction(a, b, bit);
            setFunction(b, a, bit);
        }
    }

    private static int versionInfoBits(int v) {
        // BCH(18,6) 编码。关键点：rem 每一步都必须截断到 12 位，
        // 否则会一路左移膨胀成几十位，写进去的版本位完全是垃圾。
        int rem = v;
        for (int i = 0; i < 12; i++) {
            rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
            rem &= 0xFFF;
        }
        return (v << 12) | rem;
    }

    // ---------------- 数据填充 ----------------

    private void drawData(byte[] data) {
        int[] codewords = buildCodewords(data);
        if (DEBUG_CW) {
            StringBuilder sb = new StringBuilder("FUNC row8: ");
            for (int x = 0; x < size; x++) sb.append(isFunction[8][x] ? '1' : '0');
            System.out.println(sb);
            sb = new StringBuilder("FUNC col8: ");
            for (int y = 0; y < size; y++) sb.append(isFunction[y][8] ? '1' : '0');
            System.out.println(sb);
        }

        // 蛇形走法：从最右列开始，两列一组，上下交替。
        // 注意第 6 列是定时图案，整列跳过；但跳的时候不能用 right=5
        // 去改循环变量（那样下一步 right-=2 会算错，整列序列全乱）。
        int bitIndex = 0;
        int totalBits = codewords.length * 8;

        boolean upward = true;
        for (int col = size - 1; col > 0; col -= 2) {
            if (col == 6) col = 5;      // 这是局部调整，作用在本次循环
            for (int k = 0; k < size; k++) {
                int y = upward ? size - 1 - k : k;
                for (int j = 0; j < 2; j++) {
                    int x = col - j;
                    if (x < 0) continue;
                    if (isFunction[y][x]) continue;
                    boolean bit = false;
                    if (bitIndex < totalBits) {
                        int cw = codewords[bitIndex >>> 3];
                        bit = ((cw >>> (7 - (bitIndex & 7))) & 1) == 1;
                    }
                    modules[y][x] = bit;
                    bitIndex++;
                }
            }
            upward = !upward;
        }
    }

    /** 生成最终的码字序列（数据 + 纠错交织） */
    private int[] buildCodewords(byte[] data) {
        int[] p = EC_M[version];
        int ecPerBlock = p[0];
        int numBlocks = p[1] + p[3];
        int totalDataCodewords = p[1] * p[2] + p[3] * p[4];

        // ---- 1. 组装数据位流 ----
        int[] bits = new int[totalDataCodewords * 8];
        int bp = 0;

        // 模式指示：字节模式 = 0100
        bp = appendBits(bits, bp, 0b0100, 4);
        // 长度指示
        int lenBits = version <= 9 ? 8 : 16;
        bp = appendBits(bits, bp, data.length, lenBits);
        // 数据
        for (byte b : data) {
            bp = appendBits(bits, bp, b & 0xFF, 8);
        }
        // 终止符
        int terminator = Math.min(4, bits.length - bp);
        bp = appendBits(bits, bp, 0, terminator);
        // 补齐到字节（补 0）
        while (bp % 8 != 0 && bp < bits.length) {
            bp = appendBits(bits, bp, 0, 1);
        }
        // 填充字节 0xEC / 0x11 交替
        boolean flip = true;
        while (bp < bits.length) {
            bp = appendBits(bits, bp, flip ? 0xEC : 0x11, 8);
            flip = !flip;
        }

        // 转成码字
        int[] dataCodewords = new int[totalDataCodewords];
        for (int i = 0; i < totalDataCodewords; i++) {
            int v = 0;
            for (int j = 0; j < 8; j++) {
                v = (v << 1) | bits[i * 8 + j];
            }
            dataCodewords[i] = v;
        }

        if (DEBUG_CW) {
            StringBuilder sb = new StringBuilder("DATA: ");
            for (int x : dataCodewords) sb.append(Integer.toHexString(x)).append(' ');
            System.out.println(sb);
        }

        // ---- 2. 分块 ----
        int[][] blocks = new int[numBlocks][];
        int[][] ecBlocks = new int[numBlocks][];
        int di = 0;
        int bi = 0;
        for (int g = 0; g < 2; g++) {
            int count = g == 0 ? p[1] : p[3];
            int perBlock = g == 0 ? p[2] : p[4];
            for (int i = 0; i < count; i++) {
                blocks[bi] = new int[perBlock];
                System.arraycopy(dataCodewords, di, blocks[bi], 0, perBlock);
                di += perBlock;
                ecBlocks[bi] = rsEncode(blocks[bi], ecPerBlock);
                bi++;
            }
        }

        // ---- 3. 交织 ----
        int maxData = 0;
        for (int[] b : blocks) maxData = Math.max(maxData, b.length);

        int[] result = new int[numBlocks * (maxData + ecPerBlock)];
        int ri = 0;
        for (int i = 0; i < maxData; i++) {
            for (int[] b : blocks) {
                if (i < b.length) result[ri++] = b[i];
            }
        }
        for (int i = 0; i < ecPerBlock; i++) {
            for (int[] b : ecBlocks) {
                if (i < b.length) result[ri++] = b[i];
            }
        }
        if (DEBUG_CW) {
            StringBuilder sb = new StringBuilder("CW: ");
            for (int x : result) sb.append(Integer.toHexString(x)).append(' ');
            System.out.println(sb);
        }
        return result;
    }

    /** 测试用：打印码字调试信息。只由 encode(text, forceMask, debugCw) 在单次调用内设置 */
    private static boolean DEBUG_CW = false;

    private static int appendBits(int[] bits, int pos, int val, int len) {
        for (int i = len - 1; i >= 0; i--) {
            if (pos < bits.length) {
                bits[pos++] = (val >>> i) & 1;
            }
        }
        return pos;
    }

    /** Reed-Solomon 纠错码字计算（GF(256)，本原多项式 0x11D） */
    private static int[] rsEncode(int[] data, int ecLen) {
        int[] gen = rsGenerator(ecLen);
        int[] res = new int[ecLen];
        for (int d : data) {
            int factor = (d ^ res[0]) & 0xFF;
            System.arraycopy(res, 1, res, 0, ecLen - 1);
            res[ecLen - 1] = 0;
            for (int i = 0; i < ecLen; i++) {
                res[i] ^= gfMul(gen[i], factor);
            }
        }
        return res;
    }

    private static int[] rsGenerator(int degree) {
        int[] result = new int[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = gfMul(result[j], root);
                if (j + 1 < degree) result[j] ^= result[j + 1];
            }
            root = gfMul(root, 0x02);
        }
        return result;
    }

    /** GF(256) 乘法 */
    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z & 0xFF;
    }

    // ---------------- 掩码与格式信息 ----------------

    /**
     * 选一个让罚分最低的掩码，然后写格式信息。
     * 罚分规则简化了（只看连续同色和黑白比例），够用且效果不差。
     */
    private void applyMaskAndFormat() {
        // 先把功能区和数据区记下来，方便反复试掩码
        boolean[][] base = new boolean[size][size];
        for (int y = 0; y < size; y++) {
            System.arraycopy(modules[y], 0, base[y], 0, size);
        }

        int bestMask = 0;
        int bestScore = Integer.MAX_VALUE;
        boolean[][] best = null;

        int lo = 0, hi = 8;
        if (FORCE_MASK >= 0) { lo = FORCE_MASK; hi = FORCE_MASK + 1; }

        for (int m = lo; m < hi; m++) {
            boolean[][] trial = new boolean[size][size];
            for (int y = 0; y < size; y++) {
                System.arraycopy(base[y], 0, trial[y], 0, size);
            }
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    if (isFunction[y][x]) continue;
                    if (maskHit(m, x, y)) trial[y][x] = !trial[y][x];
                }
            }
            // 写格式位
            writeFormat(trial, m);

            int score = penalty(trial);
            if (score < bestScore) {
                bestScore = score;
                bestMask = m;
                best = trial;
            }
        }

        if (best != null) {
            for (int y = 0; y < size; y++) {
                System.arraycopy(best[y], 0, modules[y], 0, size);
            }
        }
    }

    private static boolean maskHit(int m, int x, int y) {
        switch (m) {
            case 0: return (x + y) % 2 == 0;
            case 1: return y % 2 == 0;
            case 2: return x % 3 == 0;
            case 3: return (x + y) % 3 == 0;
            case 4: return ((x / 3) + (y / 2)) % 2 == 0;
            case 5: return (x * y) % 2 + (x * y) % 3 == 0;
            case 6: return ((x * y) % 2 + (x * y) % 3) % 2 == 0;
            case 7: return ((x + y) % 2 + (x * y) % 3) % 2 == 0;
            default: return false;
        }
    }

    private void writeFormat(boolean[][] mod, int mask) {
        // 纠错等级 M 的 2 位指示是 0b00
        int data = (0b00 << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        // ---- 第一份：绕左上定位图案，按 ISO 18004 规定的顺序 ----
        // 顺序是 bit14 先写，一路写到 bit0，坐标固定为下面这一串。
        // 行/列容易搞反，这里用 (行, 列) 明确写出来。
        int[][] pos1 = {
            {8, 0}, {8, 1}, {8, 2}, {8, 3}, {8, 4}, {8, 5},   // bit14..bit9
            {8, 7},                                            // bit8
            {8, 8},                                            // bit7
            {7, 8},                                            // bit6
            {5, 8}, {4, 8}, {3, 8}, {2, 8}, {1, 8}, {0, 8},   // bit5..bit0
        };
        for (int i = 0; i < pos1.length; i++) {
            int bit = 14 - i;
            mod[pos1[i][0]][pos1[i][1]] = getBit(bits, bit);
        }

        // ---- 第二份：右上横排 + 左下竖排 ----
        // 规范：右上那 8 格放 bit0..bit7（最右列是 bit0，往左递增）
        //       左下那 7 格放 bit8..bit14（最底行是 bit8，往上递增）
        for (int i = 0; i < 8; i++) {
            mod[8][size - 1 - i] = getBit(bits, i);
        }
        // 最底行（size-1）放 bit14，往上递减到 bit8。
        // 注意 size-8 那一格是固定黑点，不参与格式位。
        for (int i = 0; i < 7; i++) {
            mod[size - 1 - i][8] = getBit(bits, 14 - i);
        }
    }

    private static boolean getBit(int v, int i) {
        return ((v >>> i) & 1) == 1;
    }

    private int penalty(boolean[][] mod) {
        int score = 0;
        // 规则 1：连续 5 个以上同色
        for (int y = 0; y < size; y++) {
            int run = 1;
            for (int x = 1; x < size; x++) {
                if (mod[y][x] == mod[y][x - 1]) {
                    run++;
                } else {
                    if (run >= 5) score += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) score += 3 + (run - 5);
        }
        for (int x = 0; x < size; x++) {
            int run = 1;
            for (int y = 1; y < size; y++) {
                if (mod[y][x] == mod[y - 1][x]) {
                    run++;
                } else {
                    if (run >= 5) score += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) score += 3 + (run - 5);
        }
        // 规则 4：黑白比例偏离 50%
        int black = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (mod[y][x]) black++;
            }
        }
        int total = size * size;
        int percent = black * 100 / total;
        int dev = Math.abs(percent - 50) / 5;
        score += dev * 10;
        return score;
    }

    private void setFunction(int x, int y, boolean black) {
        if (x < 0 || x >= size || y < 0 || y >= size) return;
        modules[y][x] = black;
        isFunction[y][x] = true;
    }

    private void setFunctionRaw(int x, int y, boolean black) {
        if (x < 0 || x >= size || y < 0 || y >= size) return;
        modules[y][x] = black;
    }
}
