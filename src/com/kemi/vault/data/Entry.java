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

    /** 序列化到字节流（格式 v2），字段顺序固定 */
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
    }

    /** 从字节流读回一条（按整库格式版本分发） */
    public static Entry read(DataInputStream in, int fmt) throws Exception {
        return fmt >= 2 ? readV2(in) : readV1(in);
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
        if (query == null || query.trim().isEmpty()) return true;
        String hay = searchHaystack();
        for (String w : query.trim().toLowerCase(java.util.Locale.ROOT).split("\\s+")) {
            if (!w.isEmpty() && !hay.contains(w)) return false;
        }
        return true;
    }

    private transient String cachedHaystack;
    private transient int cachedHaystackHash;

    /** 小写搜索串缓存（P6）：字段指纹变了才重拼 */
    public String searchHaystack() {
        int h = java.util.Objects.hash(title, username, email, phone, notes,
                urls == null ? 0 : urls.hashCode(), custom == null ? 0 : custom.hashCode());
        if (cachedHaystack != null && h == cachedHaystackHash) return cachedHaystack;
        StringBuilder sb = new StringBuilder();
        appendLower(sb, title); appendLower(sb, username); appendLower(sb, email);
        appendLower(sb, phone); appendLower(sb, notes);
        if (urls != null) for (String u : urls) appendLower(sb, u);
        if (custom != null) for (Map.Entry<String, String> e : custom.entrySet()) {
            appendLower(sb, e.getKey()); appendLower(sb, e.getValue());
        }
        cachedHaystack = sb.toString();
        cachedHaystackHash = h;
        return cachedHaystack;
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
        return e;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** 从完整字节流反序列化一个条目列表，供整库加解密使用 */
    public static byte[] serializeAll(List<Entry> entries) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(VaultFormat.ENTRY_FORMAT_VERSION);
        out.writeInt(entries.size());
        for (Entry e : entries) e.write(out);
        out.flush();
        return bos.toByteArray();
    }

    /** 反序列化整个条目列表。v1（writeUTF、无 TOTP 参数）和 v2 都能读 */
    public static List<Entry> deserializeAll(byte[] data) throws Exception {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int fmt = in.readInt();
        if (fmt != 1 && fmt != VaultFormat.ENTRY_FORMAT_VERSION) {
            throw new IllegalArgumentException("条目数据版本不支持：" + fmt);
        }
        int count = in.readInt();
        if (count < 0 || count > 100_000) throw new IllegalArgumentException("条目数量异常");
        List<Entry> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) list.add(Entry.read(in, fmt));
        return list;
    }

    private static final class VaultFormat {
        /** v2：长度前缀字符串（去掉 writeUTF 的 64KB 上限）+ TOTP 算法/位数/周期 */
        static final int ENTRY_FORMAT_VERSION = 2;
    }
}
