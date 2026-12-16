package com.kemi.vault.data;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一条密码记录。
 *
 * 字段覆盖宝宝列的那几样（名称/网址、账号、密码、邮箱），
 * 再加上实际用起来会缺的东西。
 */
public final class Entry {

    /** 条目类型，决定编辑器显示哪些字段 */
    public static final int TYPE_LOGIN = 0;
    public static final int TYPE_CARD = 1;
    public static final int TYPE_NOTE = 2;
    public static final int TYPE_IDENTITY = 3;

    /** 稳定唯一标识，传条目、去重都靠它 */
    public String id;
    /** 标题：APP 名或网站名 */
    public String title = "";
    /** 类型 */
    public int type = TYPE_LOGIN;
    /** 网址，可以有多条 */
    public List<String> urls = new ArrayList<>();
    /** 用户名 / 账号 */
    public String username = "";
    /** 邮箱（有些站只用邮箱登录） */
    public String email = "";
    /** 手机号 */
    public String phone = "";
    /** 密码 */
    public String password = "";
    /** TOTP 密钥，Base32；有了它就能直接出动态码 */
    public String totpSecret = "";
    /** TOTP 哈希算法：SHA1 / SHA256 / SHA512（格式 v2 起才有，老数据默认 SHA1） */
    public String totpAlgo = "SHA1";
    /** TOTP 位数（格式 v2 起才有，老数据默认 6） */
    public int totpDigits = 6;
    /** TOTP 周期秒数（格式 v2 起才有，老数据默认 30） */
    public int totpPeriod = 30;
    /** 备注：密保问题答案之类 */
    public String notes = "";
    /** 自定义键值对，装那些奇怪的额外字段 */
    public Map<String, String> custom = new LinkedHashMap<>();
    /** 密码历史：每次改密码前把旧值推进来 */
    public List<PasswordHistory> history = new ArrayList<>();
    /** 创建时间（毫秒） */
    public long createdAt;
    /** 最后修改时间（毫秒），同步冲突靠它判断 */
    public long updatedAt;
    /** 置顶（格式 v3）：任何排序档位下置顶组排在非置顶之前 */
    public boolean pinned;
    /** 软删时刻（格式 v3）：0=未删，>0 表示在回收站 */
    public long deletedAt;
    /** 分类稳定 id（格式 v3）；"" 表示未定，靠 type 推导（老数据） */
    public String categoryId = "";
    /** 关联的原生 App 包名（格式 v3），多值；Autofill 精确全等匹配 */
    public List<String> packageNames = new ArrayList<>();
    /** v3 记录尾部未知字节（未来版本追加字段），原样往返保留，不进 UI */
    public byte[] unknownTail = new byte[0];

    /** 是否在回收站 */
    public boolean isDeleted() {
        return deletedAt > 0;
    }

    // ---------------- 包名校验与增删（格式 v3） ----------------

    /**
     * 合法包名：至少两段，每段以字母开头、只含字母/数字/下划线，
     * 总长 <=255。大小写敏感、原样保存（匹配时全等，不放宽）。
     */
    public static boolean isValidPackageName(String pkg) {
        if (pkg == null || pkg.length() < 3 || pkg.length() > 255) return false;
        int segments = 0;
        int segStart = 0;
        for (int i = 0; i <= pkg.length(); i++) {
            if (i == pkg.length() || pkg.charAt(i) == '.') {
                int segLen = i - segStart;
                if (segLen <= 0) return false;
                char first = pkg.charAt(segStart);
                if (!isAsciiLetter(first)) return false;
                for (int j = segStart + 1; j < i; j++) {
                    char c = pkg.charAt(j);
                    if (!isAsciiLetter(c) && !(c >= '0' && c <= '9') && c != '_') return false;
                }
                segments++;
                segStart = i + 1;
            }
        }
        return segments >= 2;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    /** 过滤非法/重复包名（保序），导入/QR/CSV 落位时用，不丢整条记录 */
    public static List<String> sanitizePackageNames(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String pkg : in) {
            String t = pkg == null ? "" : pkg.trim();
            if (isValidPackageName(t) && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** 加一个包名：非法或已存在返回 false */
    public boolean addPackage(String pkg) {
        String t = pkg == null ? "" : pkg.trim();
        if (!isValidPackageName(t)) return false;
        if (packageNames == null) packageNames = new ArrayList<>();
        if (packageNames.contains(t)) return false;
        packageNames.add(t);
        return true;
    }

    /** 删一个包名（全等匹配），删掉返回 true */
    public boolean removePackage(String pkg) {
        if (packageNames == null || pkg == null) return false;
        return packageNames.remove(pkg.trim());
    }

    /** 整体替换包名列表：任一非法则整单拒绝、原列表不动（全有或全无） */
    public boolean setPackageNames(List<String> pkgs) {
        List<String> clean = new ArrayList<>();
        if (pkgs != null) {
            for (String pkg : pkgs) {
                String t = pkg == null ? "" : pkg.trim();
                if (t.isEmpty()) continue;
                if (!isValidPackageName(t)) return false;
                if (!clean.contains(t)) clean.add(t);
            }
        }
        packageNames = clean;
        return true;
    }

    /** 包名精确全等命中（大小写敏感，不做子串/前缀放宽） */
    public boolean matchesPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || packageNames == null) return false;
        for (String p : packageNames) {
            if (pkg.equals(p)) return true;
        }
        return false;
    }

    /** 一个历史密码 */
    public static final class PasswordHistory {
        public String password;
        public long changedAt;

        public PasswordHistory() {
        }

        public PasswordHistory(String password, long changedAt) {
            this.password = password;
            this.changedAt = changedAt;
        }
    }

    public Entry() {
        this.id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** 生成列表里显示的副标题：优先账号，其次邮箱，其次网址 */
    /**
     * 搜索时用的副标题：优先显示**命中那一项**的上下文。
     *
     * 比如搜「API」，这条记录的备注里写了「申请 API 用」，
     * 那副标题就显示备注片段，而不是账号 —— 否则列表上看着
     * 莫名其妙冒出一条不相干的记录，用户不知道它为什么在这。
     *
     * 没有命中信息就退回普通副标题。
     */
    public String subtitleFor(String query) {
        if (query == null || query.isEmpty()) return subtitle();
        String q = query.toLowerCase(java.util.Locale.ROOT);

        // 备注命中：摘一小段带关键词的话
        if (notes != null && !notes.isEmpty()
                && notes.toLowerCase(java.util.Locale.ROOT).contains(q)) {
            // X17：备注命中只说「备注命中」，不把备注原文摘上屏（肩窥面）
            return "备注命中";
        }
        // 标题命中就没什么好说的，正常副标题即可
        if (title != null && title.toLowerCase(java.util.Locale.ROOT).contains(q)) {
            return subtitle();
        }
        if (username != null && username.toLowerCase(java.util.Locale.ROOT).contains(q)) {
            return username;
        }
        if (email != null && email.toLowerCase(java.util.Locale.ROOT).contains(q)) {
            return email;
        }
        if (phone != null && !phone.isEmpty()
                && phone.toLowerCase(java.util.Locale.ROOT).contains(q)) {
            return phone;
        }
        for (String u : urls) {
            if (u != null && u.toLowerCase(java.util.Locale.ROOT).contains(q)) return u;
        }
        // 关联账号命中（2.0.0）：副标题说明是哪个方式命中的
        for (Map.Entry<String, String> en
                : LinkedAccounts.read(this).entrySet()) {
            String name = LinkedAccounts.displayName(en.getKey());
            if (name.toLowerCase(java.util.Locale.ROOT).contains(q)
                    || en.getValue().toLowerCase(
                            java.util.Locale.ROOT).contains(q)) {
                return name + "：" + en.getValue();
            }
        }
        return subtitle();
    }

    /** 从一段长文字里剪出含关键词的片段 */
    private static String excerpt(String text, String lowerQ, String label) {
        int i = text.toLowerCase(java.util.Locale.ROOT).indexOf(lowerQ);
        if (i < 0) return text;
        // 关键词前后各留一点上下文
        int from = Math.max(0, i - 10);
        int to = Math.min(text.length(), i + lowerQ.length() + 30);
        String cut = text.substring(from, to).replace("\n", " ").trim();
        String prefix = from > 0 ? "…" : "";
        String suffix = to < text.length() ? "…" : "";
        return label + "：" + prefix + cut + suffix;
    }

    public String subtitle() {
        if (!username.isEmpty()) return username;
        if (!email.isEmpty()) return email;
        if (!urls.isEmpty()) return urls.get(0);
        return "";
    }

    /** 改密码时调用：把当前密码推进历史，再换新的 */
    public void changePassword(String newPassword) {
        if (password != null && !password.isEmpty() && !password.equals(newPassword)) {
            history.add(0, new PasswordHistory(password, System.currentTimeMillis()));
            // 历史最多留 20 条，防止库越滚越大
            while (history.size() > 20) {
                history.remove(history.size() - 1);
            }
        }
        password = newPassword;
        updatedAt = System.currentTimeMillis();
    }

    /**
     * 写一个字符串：4 字节长度 + UTF-8 原始字节。
     *
     * 格式 v2 起不用 writeUTF——它有 65535 字节上限，长备注、
     * 粘了大段文本的自定义字段会直接抛 UTFDataFormatException，
     * 整个保存失败。这里只留一个足够大的 sanity 上限防坏数据。
     */
    private static final int MAX_STR_BYTES = 16 * 1024 * 1024;

    private static void writeStr(DataOutputStream out, String s) throws Exception {
        byte[] b = nz(s).getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    private static String readStr(DataInputStream in) throws Exception {
        int len = in.readInt();
        if (len < 0 || len > MAX_STR_BYTES) throw new IllegalArgumentException("字符串长度异常");
        byte[] b = new byte[len];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    /**
     * 序列化一条的记录内容（格式 v3）：v2 全部字段同序在前，
     * 尾部追加 pinned/deletedAt/categoryId/packageNames，
     * 最后原样写回 unknownTail。长度前缀由 VaultData 负责。
     */
    public void write(DataOutputStream out) throws Exception {
        writeStr(out, id);
        writeStr(out, title);
        out.writeInt(type);
        out.writeInt(urls.size());
        for (String u : urls) writeStr(out, u);
        writeStr(out, username);
        writeStr(out, email);
        writeStr(out, phone);
        writeStr(out, password);
        writeStr(out, totpSecret);
        writeStr(out, totpAlgo);
        out.writeInt(totpDigits);
        out.writeInt(totpPeriod);
        writeStr(out, notes);
        out.writeInt(custom.size());
        for (Map.Entry<String, String> e : custom.entrySet()) {
            writeStr(out, e.getKey());
            writeStr(out, e.getValue());
        }
        out.writeInt(history.size());
        for (PasswordHistory h : history) {
            writeStr(out, h == null ? "" : h.password);
            out.writeLong(h == null ? 0L : h.changedAt);
        }
        out.writeLong(createdAt);
        out.writeLong(updatedAt);
        // ---- 格式 v3 追加字段 ----
        out.writeBoolean(pinned);
        out.writeLong(deletedAt);
        writeStr(out, categoryId);
        List<String> pkgs = sanitizePackageNames(packageNames);
        out.writeInt(pkgs.size());
        for (String pkg : pkgs) writeStr(out, pkg);
        if (unknownTail != null && unknownTail.length > 0) out.write(unknownTail);
    }

    /** 从字节流读回一条（按整库格式版本分发）；v3 的 in 必须是单条记录的完整字节 */
    public static Entry read(DataInputStream in, int fmt) throws Exception {
        if (fmt >= 3) return readV3(in);
        return fmt >= 2 ? readV2(in) : readV1(in);
    }

    /** 格式 v3 的读法：先按 v2 读公共部分，再读追加字段，剩余字节存 unknownTail */
    private static Entry readV3(DataInputStream in) throws Exception {
        Entry e = readV2(in);
        e.pinned = in.readBoolean();
        e.deletedAt = in.readLong();
        if (e.deletedAt < 0) e.deletedAt = 0;
        e.categoryId = readStr(in);
        int pkgCount = in.readInt();
        if (pkgCount < 0 || pkgCount > 100) throw new IllegalArgumentException("包名数量异常");
        e.packageNames = new ArrayList<>();
        for (int i = 0; i < pkgCount; i++) {
            String pkg = readStr(in);
            if (isValidPackageName(pkg) && !e.packageNames.contains(pkg)) {
                e.packageNames.add(pkg);
            }
        }
        int tail = in.available();
        if (tail > 0) {
            e.unknownTail = new byte[tail];
            in.readFully(e.unknownTail);
        }
        return e;
    }

    /** 格式 v2 的读法：长度前缀字符串 + TOTP 参数 */
    private static Entry readV2(DataInputStream in) throws Exception {
        Entry e = new Entry();
        e.id = readStr(in);
        e.title = readStr(in);
        e.type = in.readInt();
        int urlCount = in.readInt();
        if (urlCount < 0 || urlCount > 1000) throw new IllegalArgumentException("网址数量异常");
        e.urls.clear();
        for (int i = 0; i < urlCount; i++) e.urls.add(readStr(in));
        e.username = readStr(in);
        e.email = readStr(in);
        e.phone = readStr(in);
        e.password = readStr(in);
        e.totpSecret = readStr(in);
        e.totpAlgo = readStr(in);
        if (e.totpAlgo == null || e.totpAlgo.isEmpty()) e.totpAlgo = "SHA1";
        e.totpDigits = in.readInt();
        if (e.totpDigits < 6 || e.totpDigits > 8) e.totpDigits = 6;
        e.totpPeriod = in.readInt();
        if (e.totpPeriod <= 0 || e.totpPeriod > 300) e.totpPeriod = 30;
        e.notes = readStr(in);
        int customCount = in.readInt();
        if (customCount < 0 || customCount > 1000) throw new IllegalArgumentException("自定义字段数量异常");
        e.custom.clear();
        for (int i = 0; i < customCount; i++) {
            e.custom.put(readStr(in), readStr(in));
        }
        int histCount = in.readInt();
        if (histCount < 0 || histCount > 1000) throw new IllegalArgumentException("历史数量异常");
        e.history.clear();
        for (int i = 0; i < histCount; i++) {
            PasswordHistory h = new PasswordHistory();
            h.password = readStr(in);
            h.changedAt = in.readLong();
            e.history.add(h);
        }
        e.createdAt = in.readLong();
        e.updatedAt = in.readLong();
        return e;
    }

    /** 格式 v1 的读法（writeUTF），只为读老库保留，TOTP 参数取默认 */
    private static Entry readV1(DataInputStream in) throws Exception {
        Entry e = new Entry();
        e.id = in.readUTF();
        e.title = in.readUTF();
        e.type = in.readInt();
        int urlCount = in.readInt();
        if (urlCount < 0 || urlCount > 1000) throw new IllegalArgumentException("网址数量异常");
        e.urls.clear();
        for (int i = 0; i < urlCount; i++) e.urls.add(in.readUTF());
        e.username = in.readUTF();
        e.email = in.readUTF();
        e.phone = in.readUTF();
        e.password = in.readUTF();
        e.totpSecret = in.readUTF();
        e.notes = in.readUTF();
        int customCount = in.readInt();
        if (customCount < 0 || customCount > 1000) throw new IllegalArgumentException("自定义字段数量异常");
        e.custom.clear();
        for (int i = 0; i < customCount; i++) {
            e.custom.put(in.readUTF(), in.readUTF());
        }
        int histCount = in.readInt();
        if (histCount < 0 || histCount > 1000) throw new IllegalArgumentException("历史数量异常");
        e.history.clear();
        for (int i = 0; i < histCount; i++) {
            PasswordHistory h = new PasswordHistory();
            h.password = in.readUTF();
            h.changedAt = in.readLong();
            e.history.add(h);
        }
        e.createdAt = in.readLong();
        e.updatedAt = in.readLong();
        return e;
    }

    /** 多关键词 AND 搜索（F1）：空格拆词，每词都要在任一字段命中 */
    public boolean matchesQuery(String query) {
        return matchesWords(splitQuery(query));
    }

    /** 查询词预拆（星P5/N25：整表搜索只拆一次，不逐条 split） */
    public static java.util.List<String> splitQuery(String query) {
        java.util.List<String> out = new ArrayList<>();
        if (query == null) return out;
        for (String w : query.trim().toLowerCase(java.util.Locale.ROOT).split("\\s+")) {
            if (!w.isEmpty()) out.add(w);
        }
        return out;
    }

    public boolean matchesWords(java.util.List<String> words) {
        if (words == null || words.isEmpty()) return true;
        String hay = searchHaystack();
        for (String w : words) {
            if (!hay.contains(w)) return false;
        }
        return true;
    }

    private transient String cachedHaystack;
    private transient long cachedHaystackHash;

    /** 锁库时清搜索缓存明文（星N25），Vault.lock 统一调用 */
    public void clearSearchCache() {
        cachedHaystack = null;
        cachedHaystackHash = 0;
    }

    /**
     * 小写搜索串缓存：64 位 FNV 指纹（旧 32 位 Objects.hash
     * 碰撞会返回陈旧结果，星N25），字段变了才重拼。
     */
    public String searchHaystack() {
        long h = haystackFingerprint();
        if (cachedHaystack != null && h == cachedHaystackHash) return cachedHaystack;
        StringBuilder sb = new StringBuilder();
        appendLower(sb, title); appendLower(sb, username); appendLower(sb, email);
        appendLower(sb, phone); appendLower(sb, notes);
        if (urls != null) for (String u : urls) appendLower(sb, u);
        if (custom != null) for (Map.Entry<String, String> e : custom.entrySet()) {
            appendLower(sb, e.getKey()); appendLower(sb, e.getValue());
        }
        // 关联账号方式名进索引（2.0.0）：邮箱/手机号走
        // 专用字段、custom 里没有键名，不补的话搜方式名
        // 不命中（其余方式键名本就在 custom 里）；其他
        // 方式补去前缀的显示名。read() 的输入（email/
        // phone/custom）都在指纹里，缓存失效口径不变。
        for (String k : LinkedAccounts.read(this).keySet()) {
            appendLower(sb, LinkedAccounts.displayName(k));
        }
        cachedHaystack = sb.toString();
        cachedHaystackHash = h;
        return cachedHaystack;
    }

    private long haystackFingerprint() {
        long h = 0xcbf29ce484222325L;
        String[] fields = {title, username, email, phone, notes};
        for (String f : fields) h = fnv(h, f);
        if (urls != null) for (String u : urls) h = fnv(h, u);
        if (custom != null) {
            for (Map.Entry<String, String> e : custom.entrySet()) {
                h = fnv(h, e.getKey());
                h = fnv(h, e.getValue());
            }
        }
        return h;
    }

    private static long fnv(long h, String s) {
        if (s == null) return h * 0x100000001b3L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        h ^= 0x9e37;
        h *= 0x100000001b3L;
        return h;
    }

    private static void appendLower(StringBuilder sb, String s) {
        if (s != null && !s.isEmpty()) sb.append(s.toLowerCase(java.util.Locale.ROOT)).append('\n');
    }

    /** 深拷贝，编辑时用副本，取消就不影响原件 */
    public Entry copy() {
        Entry e = new Entry();
        e.id = id;
        e.title = title;
        e.type = type;
        e.urls = new ArrayList<>(urls);
        e.username = username;
        e.email = email;
        e.phone = phone;
        e.password = password;
        e.totpSecret = totpSecret;
        e.totpAlgo = totpAlgo;
        e.totpDigits = totpDigits;
        e.totpPeriod = totpPeriod;
        e.notes = notes;
        e.custom = new LinkedHashMap<>(custom);
        e.history = new ArrayList<>();
        for (PasswordHistory h : history) {
            e.history.add(new PasswordHistory(h.password, h.changedAt));
        }
        e.createdAt = createdAt;
        e.updatedAt = updatedAt;
        e.pinned = pinned;
        e.deletedAt = deletedAt;
        e.categoryId = categoryId == null ? "" : categoryId;
        e.packageNames = packageNames == null
                ? new ArrayList<String>() : new ArrayList<>(packageNames);
        e.unknownTail = unknownTail == null ? new byte[0] : unknownTail.clone();
        return e;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * 条目列表 -> 整库明文字节（格式 v3，无分类/墓碑段内容）。
     * 整库序列化请走 VaultData（带分类/墓碑）；此方法保留给旧调用方与测试。
     */
    public static byte[] serializeAll(List<Entry> entries) throws Exception {
        VaultData d = new VaultData();
        if (entries != null) d.entries.addAll(entries);
        return VaultData.serialize(d);
    }

    /**
     * 整库明文字节 -> 条目列表。v1/v2/v3 都能读；
     * 分类/墓碑段在此丢弃，需要它们请用 VaultData.deserialize。
     */
    public static List<Entry> deserializeAll(byte[] data) throws Exception {
        return VaultData.deserialize(data).entries;
    }

}
